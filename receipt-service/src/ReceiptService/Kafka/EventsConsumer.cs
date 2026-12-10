using System.Text;
using System.Text.Json;
using Confluent.Kafka;
using Confluent.Kafka.Admin;
using Microsoft.Extensions.Options;
using ReceiptService.Events;
using ReceiptService.Receipts;

namespace ReceiptService.Kafka;

/// <summary>
/// Reads orders.events and payments.events in its own consumer group, so it sees every event
/// alongside payment-service and order-service without taking any away from them.
/// Offsets are committed only after the event's database transaction has committed:
/// a crash in between means the event is read again, and processed_events makes that harmless.
/// </summary>
public sealed class EventsConsumer(
    IOptions<KafkaOptions> options, IServiceScopeFactory scopes, ILogger<EventsConsumer> log) : BackgroundService
{
    protected override Task ExecuteAsync(CancellationToken stop) =>
        // Consume() blocks, so the loop gets its own thread instead of a pool thread
        Task.Factory.StartNew(() => RunAsync(stop), stop, TaskCreationOptions.LongRunning, TaskScheduler.Default)
            .Unwrap();

    private async Task RunAsync(CancellationToken stop)
    {
        await EnsureTopicsAsync();
        var config = new ConsumerConfig
        {
            BootstrapServers = options.Value.BootstrapServers,
            GroupId = options.Value.GroupId,
            AutoOffsetReset = AutoOffsetReset.Earliest,
            EnableAutoCommit = false,
            // partition i of both topics goes to the same instance, so one instance sees both
            // events for an order (they share the key, so they share the partition number)
            PartitionAssignmentStrategy = PartitionAssignmentStrategy.Range,
        };
        using var consumer = new ConsumerBuilder<string, string>(config).Build();
        consumer.Subscribe([Topics.OrderEvents, Topics.PaymentEvents]);
        log.LogInformation("consuming {Orders} and {Payments}", Topics.OrderEvents, Topics.PaymentEvents);

        while (!stop.IsCancellationRequested)
        {
            ConsumeResult<string, string>? record = null;
            try
            {
                record = consumer.Consume(stop);
                var header = record.Message.Headers?.FirstOrDefault(h => h.Key == Topics.EventTypeHeader);
                var type = header is null ? "" : Encoding.UTF8.GetString(header.GetValueBytes());

                using (var scope = scopes.CreateScope())
                {
                    var ledger = scope.ServiceProvider.GetRequiredService<ReceiptLedger>();
                    await ledger.HandleAsync(type, record.Message.Value, stop);
                }
                consumer.Commit(record);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (JsonException e) when (record is not null)
            {
                // a malformed event will never parse; log it and move on rather than block the partition
                log.LogError(e, "skipping unreadable event at {Position}", record.TopicPartitionOffset);
                consumer.Commit(record);
            }
            catch (ConsumeException e)
            {
                log.LogWarning("consume error: {Reason}", e.Error.Reason);
            }
            catch (Exception e) when (record is not null)
            {
                // e.g. the database is down: rewind to this event and try again shortly
                log.LogError(e, "failed to apply event at {Position}, retrying", record.TopicPartitionOffset);
                consumer.Seek(record.TopicPartitionOffset);
                await Task.Delay(TimeSpan.FromSeconds(1), stop);
            }
        }
        consumer.Close();
    }

    /// <summary>
    /// Creates both topics with the shared partition count if nobody has yet. Every orderflow
    /// service does this, so whichever starts first, no consumer subscribes to a missing topic.
    /// </summary>
    private async Task EnsureTopicsAsync()
    {
        using var admin = new AdminClientBuilder(new AdminClientConfig { BootstrapServers = options.Value.BootstrapServers })
            .Build();
        try
        {
            await admin.CreateTopicsAsync(
            [
                new TopicSpecification { Name = Topics.OrderEvents, NumPartitions = Topics.Partitions, ReplicationFactor = 1 },
                new TopicSpecification { Name = Topics.PaymentEvents, NumPartitions = Topics.Partitions, ReplicationFactor = 1 },
            ]);
        }
        catch (CreateTopicsException e) when (e.Results.All(r => r.Error.Code is ErrorCode.NoError or ErrorCode.TopicAlreadyExists))
        {
            // already there: the usual case
        }
    }
}
