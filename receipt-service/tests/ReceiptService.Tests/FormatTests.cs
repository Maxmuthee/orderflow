using System.Text.Json;
using ReceiptService.Events;
using ReceiptService.Receipts;

namespace ReceiptService.Tests;

public class FormatTests
{
    [Theory]
    [InlineData(509700, "KES 5,097.00")]
    [InlineData(79900, "KES 799.00")]
    [InlineData(99, "KES 0.99")]
    public void MoneyUsesGroupedShillings(long cents, string expected) =>
        Assert.Equal(expected, Format.Money("KES", cents));

    [Fact]
    public void ReceiptNumbersArePadded() => Assert.Equal("R-001001", Format.Number(1001));

    [Fact]
    public void ReadsJavaInstantsWithNanoseconds()
    {
        // Java's Instant.now() can print 9 fraction digits; .NET's parser stops at 7
        var e = JsonSerializer.Deserialize<PaymentResult>("""
            {"eventId":"00000000-0000-0000-0000-000000000001","orderId":"00000000-0000-0000-0000-000000000002",
             "customerId":"00000000-0000-0000-0000-000000000003","paymentId":"00000000-0000-0000-0000-000000000004",
             "status":"SUCCEEDED","failureReason":null,"amountCents":509700,"currency":"KES",
             "occurredAt":"2026-12-10T19:15:06.412720598Z"}
            """, EventJson.Options)!;
        Assert.Equal(new DateTimeOffset(2026, 12, 10, 19, 15, 6, TimeSpan.Zero).AddTicks(4127205), e.OccurredAt);
    }
}
