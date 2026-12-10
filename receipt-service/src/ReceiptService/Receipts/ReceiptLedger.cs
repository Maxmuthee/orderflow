using System.Text.Json;
using Microsoft.EntityFrameworkCore;
using ReceiptService.Data;
using ReceiptService.Events;

namespace ReceiptService.Receipts;

/// <summary>
/// Turns order and payment events into receipts. The two topics are not ordered relative to
/// each other, so the payment may arrive before the order: whichever comes first is stored,
/// and the receipt is issued once both are known. Each event is applied in one transaction
/// together with its id in processed_events, so a redelivered event changes nothing.
/// </summary>
public sealed class ReceiptLedger(ReceiptsDb db, ILogger<ReceiptLedger> log)
{
    public async Task HandleAsync(string eventType, string json, CancellationToken ct)
    {
        switch (eventType)
        {
            case OrderCreated.Type:
                await OnOrderCreated(Read<OrderCreated>(json), ct);
                break;
            case PaymentResult.Type:
                await OnPaymentResult(Read<PaymentResult>(json), ct);
                break;
            // OrderCancelled and anything newer: nothing to do for receipts
        }
    }

    private async Task OnOrderCreated(OrderCreated e, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        if (!await FirstTime(e.EventId, ct)) return;

        if (await db.Orders.FindAsync([e.OrderId], ct) is null)
        {
            db.Orders.Add(new OrderSnapshot
            {
                OrderId = e.OrderId,
                CustomerId = e.CustomerId,
                CustomerEmail = e.CustomerEmail,
                Currency = e.Currency,
                TotalCents = e.TotalCents,
                LinesJson = JsonSerializer.Serialize(e.Items, EventJson.Options),
                PlacedAt = e.OccurredAt,
            });
            await db.SaveChangesAsync(ct);
        }
        await TryIssue(e.OrderId, ct);
        await tx.CommitAsync(ct);
    }

    private async Task OnPaymentResult(PaymentResult e, CancellationToken ct)
    {
        await using var tx = await db.Database.BeginTransactionAsync(ct);
        if (!await FirstTime(e.EventId, ct)) return;

        var payment = await db.Payments.FindAsync([e.OrderId], ct);
        if (payment is null)
        {
            db.Payments.Add(new PaymentRecord
            {
                OrderId = e.OrderId, PaymentId = e.PaymentId, Status = e.Status,
                AmountCents = e.AmountCents, OccurredAt = e.OccurredAt,
            });
        }
        else
        {
            payment.Status = e.Status;
            if (e.Status != "REFUNDED") payment.OccurredAt = e.OccurredAt;
        }

        if (e.Status == "REFUNDED" && await db.Receipts.FindAsync([e.OrderId], ct) is { } receipt)
        {
            receipt.Status = "REFUNDED";
            receipt.RefundedAt = e.OccurredAt;
            log.LogInformation("receipt {Number} for order {OrderId} marked refunded", Format.Number(receipt.Number), e.OrderId);
        }
        await db.SaveChangesAsync(ct);
        await TryIssue(e.OrderId, ct);
        await tx.CommitAsync(ct);
    }

    private async Task TryIssue(Guid orderId, CancellationToken ct)
    {
        if (await db.Receipts.AnyAsync(r => r.OrderId == orderId, ct)) return;
        var order = await db.Orders.FindAsync([orderId], ct);
        var payment = await db.Payments.FindAsync([orderId], ct);
        if (order is null || payment is not { Status: "SUCCEEDED" }) return;

        var receipt = new Receipt
        {
            OrderId = orderId,
            CustomerId = order.CustomerId,
            Currency = order.Currency,
            TotalCents = order.TotalCents,
            LinesJson = order.LinesJson,
            Status = "PAID",
            PaidAt = payment.OccurredAt,
            IssuedAt = DateTimeOffset.UtcNow,
        };
        db.Receipts.Add(receipt);
        await db.SaveChangesAsync(ct);
        log.LogInformation("issued receipt {Number} for order {OrderId}, {Total}",
            Format.Number(receipt.Number), orderId, Format.Money(receipt.Currency, receipt.TotalCents));
    }

    private async Task<bool> FirstTime(Guid eventId, CancellationToken ct) =>
        await db.Database.ExecuteSqlInterpolatedAsync(
            $"insert into processed_events (event_id, processed_at) values ({eventId}, now()) on conflict do nothing", ct) == 1;

    private static T Read<T>(string json) =>
        JsonSerializer.Deserialize<T>(json, EventJson.Options) ?? throw new JsonException("empty event");
}
