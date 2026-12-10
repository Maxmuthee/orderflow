using System.Globalization;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace ReceiptService.Events;

/// <summary>Topic names and header shared with the Java services (common/events/Topics.java).</summary>
public static class Topics
{
    public const string OrderEvents = "orders.events";
    public const string PaymentEvents = "payments.events";
    public const string EventTypeHeader = "event-type";
    public const int Partitions = 3;
}

public sealed record OrderCreated(
    Guid EventId, Guid OrderId, Guid CustomerId, string? CustomerEmail, long TotalCents, string Currency,
    IReadOnlyList<OrderLine> Items, DateTimeOffset OccurredAt)
{
    public const string Type = "OrderCreated";
}

public sealed record OrderLine(Guid ProductId, string Sku, string? Name, int Quantity, long UnitPriceCents);

public sealed record PaymentResult(
    Guid EventId, Guid OrderId, Guid CustomerId, Guid PaymentId, string Status, string? FailureReason,
    long AmountCents, string Currency, DateTimeOffset OccurredAt)
{
    public const string Type = "PaymentResult";
}

public static class EventJson
{
    /// <summary>camelCase, as Jackson writes it on the Java side.</summary>
    public static readonly JsonSerializerOptions Options = new(JsonSerializerDefaults.Web)
    {
        Converters = { new NanosecondInstantConverter() },
    };
}

/// <summary>
/// Java's Instant can carry nanoseconds ("...06.412720598Z"); .NET keeps 100 ns ticks and its
/// parser refuses more than 7 fraction digits, so trim the extra ones before parsing.
/// </summary>
public sealed class NanosecondInstantConverter : JsonConverter<DateTimeOffset>
{
    public override DateTimeOffset Read(ref Utf8JsonReader reader, Type type, JsonSerializerOptions options)
    {
        var text = reader.GetString() ?? throw new JsonException("expected an ISO-8601 instant");
        var dot = text.IndexOf('.');
        if (dot >= 0)
        {
            var end = dot + 1;
            while (end < text.Length && char.IsDigit(text[end])) end++;
            if (end - dot - 1 > 7) text = text[..(dot + 8)] + text[end..];
        }
        return DateTimeOffset.Parse(text, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal);
    }

    public override void Write(Utf8JsonWriter writer, DateTimeOffset value, JsonSerializerOptions options) =>
        writer.WriteStringValue(value.ToUniversalTime().ToString("O", CultureInfo.InvariantCulture));
}
