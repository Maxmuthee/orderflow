var builder = WebApplication.CreateBuilder(args);
builder.Services.AddHealthChecks();

var app = builder.Build();
app.MapHealthChecks("/health");
app.Run();

// lets the integration tests start the app with WebApplicationFactory<Program>
public partial class Program;
