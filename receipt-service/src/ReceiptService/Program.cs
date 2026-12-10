using Microsoft.EntityFrameworkCore;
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

var app = builder.Build();

// apply migrations on start; one replica at a time is fine for this service's size
using (var scope = app.Services.CreateScope())
{
    await scope.ServiceProvider.GetRequiredService<ReceiptsDb>().Database.MigrateAsync();
}

app.MapHealthChecks("/health");
app.Run();

// lets the integration tests start the app with WebApplicationFactory<Program>
public partial class Program;
