using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Confluent.Kafka;
using Microsoft.AspNetCore.Authentication.JwtBearer;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Mvc.Testing;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.IdentityModel.JsonWebTokens;
using Microsoft.IdentityModel.Tokens;
using ReceiptService.Data;
using ReceiptService.Events;
using Testcontainers.Kafka;
using Testcontainers.PostgreSql;

namespace ReceiptService.Tests;

/// <summary>Real PostgreSQL and Kafka, the real app; only the token signing key is the test's own.</summary>
public sealed class Stack : IAsyncLifetime
{
    public readonly PostgreSqlContainer Postgres = new PostgreSqlBuilder("postgres:17-alpine").Build();
    public readonly KafkaContainer Kafka = new KafkaBuilder("apache/kafka:4.4.0").Build();
    public static readonly RsaSecurityKey Key = new(RSA.Create(2048)) { KeyId = "test" };
    public WebApplicationFactory<Program> App = null!;
    public IProducer<string, string> Producer = null!;

    public async ValueTask InitializeAsync()
    {
        await Task.WhenAll(Postgres.StartAsync(), Kafka.StartAsync());
        App = new WebApplicationFactory<Program>().WithWebHostBuilder(b =>
        {
            b.UseSetting("ConnectionStrings:Receipts", Postgres.GetConnectionString());
            b.UseSetting("Kafka:BootstrapServers", Kafka.GetBootstrapAddress());
            b.ConfigureServices(s => s.PostConfigure<JwtBearerOptions>(JwtBearerDefaults.AuthenticationScheme,
                o => o.TokenValidationParameters.IssuerSigningKeyResolver = (_, _, _, _) => [Key]));
        });
        _ = App.Server; // start it, and with it the Kafka consumer
        Producer = new ProducerBuilder<string, string>(new ProducerConfig { BootstrapServers = Kafka.GetBootstrapAddress() })
            .Build();
    }

    public async ValueTask DisposeAsync()
    {
        Producer.Dispose();
        await App.DisposeAsync();
        await Task.WhenAll(Postgres.DisposeAsync().AsTask(), Kafka.DisposeAsync().AsTask());
    }

    public static string Token(Guid user, string role = "CUSTOMER") => new JsonWebTokenHandler().CreateToken(
        new SecurityTokenDescriptor
        {
            Issuer = "orderflow-auth",
            Expires = DateTime.UtcNow.AddMinutes(10),
            Claims = new Dictionary<string, object> { ["sub"] = user.ToString(), ["roles"] = new[] { role } },
            SigningCredentials = new SigningCredentials(Key, SecurityAlgorithms.RsaSha256),
        });
}

public sealed class ReceiptFlowTests(Stack stack) : IClassFixture<Stack>
{
    private static readonly Guid Kettle = Guid.Parse("0193a0c4-0000-7000-8000-000000000001");
    private static readonly Guid Tea = Guid.Parse("0193a0c4-0000-7000-8000-000000000004");

    private OrderCreated Order(Guid orderId, Guid customer) => new(
        Guid.NewGuid(), orderId, customer, "amina.wanjiru@example.co.ke", 509700, "KES",
        [new OrderLine(Kettle, "KTL-ELEC-17", "Electric kettle 1.7 L", 1, 349900),
         new OrderLine(Tea, "TEA-KTDA-1KG", "Kericho black tea, 1 kg", 2, 79900)],
        DateTimeOffset.UtcNow);

    private PaymentResult Payment(Guid orderId, Guid customer, string status) => new(
        Guid.NewGuid(), orderId, customer, Guid.NewGuid(), status, status == "FAILED" ? "card_declined" : null,
        509700, "KES", DateTimeOffset.UtcNow);

    private async Task Send(string topic, Guid key, string type, object evt)
    {
        var message = new Message<string, string>
        {
            Key = key.ToString(),
            Value = JsonSerializer.Serialize(evt, evt.GetType(), EventJson.Options),
            Headers = [new Header(Topics.EventTypeHeader, Encoding.UTF8.GetBytes(type))],
        };
        await stack.Producer.ProduceAsync(topic, message, TestContext.Current.CancellationToken);
    }

    private async Task<HttpResponseMessage> Get(string path, Guid user, string role = "CUSTOMER")
    {
        var http = stack.App.CreateClient();
        http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", Stack.Token(user, role));
        return await http.GetAsync(path, TestContext.Current.CancellationToken);
    }

    private async Task<JsonElement> WaitForReceipt(Guid orderId, Guid customer, Func<JsonElement, bool>? until = null)
    {
        for (var i = 0; i < 80; i++)
        {
            var res = await Get($"/api/receipts/{orderId}", customer);
            if (res.StatusCode == HttpStatusCode.OK)
            {
                var body = await res.Content.ReadFromJsonAsync<JsonElement>(TestContext.Current.CancellationToken);
                if (until is null || until(body)) return body;
            }
            await Task.Delay(250, TestContext.Current.CancellationToken);
        }
        throw new TimeoutException($"no receipt for order {orderId}");
    }

    [Fact]
    public async Task OrderThenPaymentIssuesAReceiptOnlyItsOwnerCanRead()
    {
        Guid order = Guid.NewGuid(), amina = Guid.NewGuid();
        await Send(Topics.OrderEvents, order, OrderCreated.Type, Order(order, amina));
        await Send(Topics.PaymentEvents, order, PaymentResult.Type, Payment(order, amina, "SUCCEEDED"));

        var receipt = await WaitForReceipt(order, amina);
        Assert.StartsWith("R-00", receipt.GetProperty("number").GetString());
        Assert.Equal("PAID", receipt.GetProperty("status").GetString());
        Assert.Equal("KES 5,097.00", receipt.GetProperty("total").GetString());
        var tea = receipt.GetProperty("lines")[1];
        Assert.Equal("Kericho black tea, 1 kg", tea.GetProperty("name").GetString());
        Assert.Equal("KES 1,598.00", tea.GetProperty("lineTotal").GetString());

        Assert.Equal(HttpStatusCode.NotFound, (await Get($"/api/receipts/{order}", Guid.NewGuid())).StatusCode);
        Assert.Equal(HttpStatusCode.OK, (await Get($"/api/receipts/{order}", Guid.NewGuid(), "ADMIN")).StatusCode);
        var mine = await (await Get("/api/receipts", amina)).Content.ReadFromJsonAsync<JsonElement>(
            TestContext.Current.CancellationToken);
        Assert.Equal(1, mine.GetArrayLength());
    }

    [Fact]
    public async Task PaymentArrivingBeforeTheOrderStillIssuesOneReceipt()
    {
        Guid order = Guid.NewGuid(), amina = Guid.NewGuid();
        var paid = Payment(order, amina, "SUCCEEDED");
        var created = Order(order, amina);
        // the two topics are not ordered relative to each other; send them the "wrong" way round, twice
        await Send(Topics.PaymentEvents, order, PaymentResult.Type, paid);
        await Send(Topics.PaymentEvents, order, PaymentResult.Type, paid);
        await Send(Topics.OrderEvents, order, OrderCreated.Type, created);
        await Send(Topics.OrderEvents, order, OrderCreated.Type, created);

        await WaitForReceipt(order, amina);
        using var scope = stack.App.Services.CreateScope();
        var db = scope.ServiceProvider.GetRequiredService<ReceiptsDb>();
        Assert.Equal(1, await db.Receipts.CountAsync(r => r.OrderId == order, TestContext.Current.CancellationToken));
    }

    [Fact]
    public async Task RefundMarksTheReceiptAndDeclinedOrdersGetNone()
    {
        Guid order = Guid.NewGuid(), declined = Guid.NewGuid(), amina = Guid.NewGuid();
        await Send(Topics.OrderEvents, order, OrderCreated.Type, Order(order, amina));
        await Send(Topics.PaymentEvents, order, PaymentResult.Type, Payment(order, amina, "SUCCEEDED"));
        await WaitForReceipt(order, amina);
        await Send(Topics.PaymentEvents, order, PaymentResult.Type, Payment(order, amina, "REFUNDED"));
        var refunded = await WaitForReceipt(order, amina, r => r.GetProperty("status").GetString() == "REFUNDED");
        Assert.NotEqual(JsonValueKind.Null, refunded.GetProperty("refundedAt").ValueKind);

        await Send(Topics.OrderEvents, declined, OrderCreated.Type, Order(declined, amina));
        await Send(Topics.PaymentEvents, declined, PaymentResult.Type, Payment(declined, amina, "FAILED"));
        await Task.Delay(2000, TestContext.Current.CancellationToken);
        Assert.Equal(HttpStatusCode.NotFound, (await Get($"/api/receipts/{declined}", amina)).StatusCode);
    }

    [Fact]
    public async Task NoTokenNoReceipt()
    {
        var res = await stack.App.CreateClient().GetAsync($"/api/receipts/{Guid.NewGuid()}",
            TestContext.Current.CancellationToken);
        Assert.Equal(HttpStatusCode.Unauthorized, res.StatusCode);
    }
}
