namespace ReceiptService.Kafka;

public sealed class KafkaOptions
{
    public required string BootstrapServers { get; set; }
    public string GroupId { get; set; } = "receipt-service";
}
