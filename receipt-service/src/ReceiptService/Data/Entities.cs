namespace ReceiptService.Data;

/// <summary>What the order looked like when it was placed (from OrderCreated).</summary>
public class OrderSnapshot
{
    public Guid OrderId { get; set; }
    public Guid CustomerId { get; set; }
    public string? CustomerEmail { get; set; }
    public required string Currency { get; set; }
    public long TotalCents { get; set; }
    /// <summary>The order lines as JSON (jsonb), copied as they were at checkout.</summary>
    public required string LinesJson { get; set; }
    public DateTimeOffset PlacedAt { get; set; }
}

/// <summary>The latest payment outcome for an order (from PaymentResult).</summary>
public class PaymentRecord
{
    public Guid OrderId { get; set; }
    public Guid PaymentId { get; set; }
    public required string Status { get; set; }
    public long AmountCents { get; set; }
    public DateTimeOffset OccurredAt { get; set; }
}

/// <summary>Issued once both the order and a successful payment are known.</summary>
public class Receipt
{
    public Guid OrderId { get; set; }
    /// <summary>Sequential, from the receipt_numbers sequence: receipts need gap-free-ish, human-readable numbers.</summary>
    public long Number { get; set; }
    public Guid CustomerId { get; set; }
    public required string Currency { get; set; }
    public long TotalCents { get; set; }
    public required string LinesJson { get; set; }
    public required string Status { get; set; }
    public DateTimeOffset PaidAt { get; set; }
    public DateTimeOffset IssuedAt { get; set; }
    public DateTimeOffset? RefundedAt { get; set; }
}

/// <summary>Event ids already handled: Kafka delivers at least once.</summary>
public class ProcessedEvent
{
    public Guid EventId { get; set; }
    public DateTimeOffset ProcessedAt { get; set; }
}
