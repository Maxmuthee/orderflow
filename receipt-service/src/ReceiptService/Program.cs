using Microsoft.AspNetCore.Authentication.JwtBearer;
using Microsoft.EntityFrameworkCore;
using ReceiptService.Auth;
using ReceiptService.Data;
using ReceiptService.Kafka;
using ReceiptService.Receipts;

var builder = WebApplication.CreateBuilder(args);

builder.Services.AddDbContext<ReceiptsDb>(o => o
    .UseNpgsql(builder.Configuration.GetConnectionString("Receipts"))
    .UseSnakeCaseNamingConvention());
builder.Services.AddHealthChecks().AddDbContextCheck<ReceiptsDb>();

builder.Services.AddScoped<ReceiptLedger>();
builder.Services.AddOptions<KafkaOptions>().BindConfiguration("Kafka").ValidateOnStart();
builder.Services.AddHostedService<EventsConsumer>();

// tokens from auth-service: RS256, verified with its public keys (JWKS), never a shared secret
builder.Services.AddHttpClient<JwksKeys>();
builder.Services.AddSingleton(sp => sp.GetRequiredService<IHttpClientFactory>().CreateClient(nameof(JwksKeys)));
builder.Services.AddSingleton<JwksKeys>();
builder.Services.AddAuthentication(JwtBearerDefaults.AuthenticationScheme).AddJwtBearer();
builder.Services.AddOptions<JwtBearerOptions>(JwtBearerDefaults.AuthenticationScheme)
    .Configure<JwksKeys>((o, keys) =>
    {
        o.MapInboundClaims = false;   // keep "sub" and "roles" as auth-service wrote them
        o.TokenValidationParameters = new()
        {
            ValidIssuer = builder.Configuration["Auth:Issuer"],
            ValidateAudience = false,
            ValidAlgorithms = ["RS256"],
            NameClaimType = "sub",
            RoleClaimType = "roles",
            IssuerSigningKeyResolver = (_, _, kid, _) => keys.Resolve(kid),
        };
    });
builder.Services.AddAuthorization();
builder.Services.AddOpenApi();

var app = builder.Build();

// apply migrations on start; one replica at a time is fine for this service's size
using (var scope = app.Services.CreateScope())
{
    await scope.ServiceProvider.GetRequiredService<ReceiptsDb>().Database.MigrateAsync();
}

app.UseAuthentication();
app.UseAuthorization();
app.MapHealthChecks("/health");
app.MapOpenApi();
app.MapReceipts();
app.Run();

// lets the integration tests start the app with WebApplicationFactory<Program>
public partial class Program;
