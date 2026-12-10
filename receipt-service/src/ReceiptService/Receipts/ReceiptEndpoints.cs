using System.Security.Claims;
using System.Text.Json;
using Microsoft.EntityFrameworkCore;
using ReceiptService.Data;
using ReceiptService.Events;

namespace ReceiptService.Receipts;

public static class ReceiptEndpoints
{
    public sealed record LineView(string Sku, string Name, int Quantity, string UnitPrice, string LineTotal);

    public sealed record ReceiptView(
        string Number, Guid OrderId, string Status, IReadOnlyList<LineView> Lines, string Total,
        DateTimeOffset PaidAt, DateTimeOffset IssuedAt, DateTimeOffset? RefundedAt);

    public static void MapReceipts(this WebApplication app)
    {
        var api = app.MapGroup("/api/receipts").RequireAuthorization();

        api.MapGet("/{orderId:guid}", async (Guid orderId, ClaimsPrincipal user, ReceiptsDb db) =>
        {
            var r = await db.Receipts.AsNoTracking().FirstOrDefaultAsync(x => x.OrderId == orderId);
            // someone else's receipt looks the same as a missing one: ids can't be probed
            return r is null || (r.CustomerId != UserId(user) && !user.IsInRole("ADMIN"))
                ? Results.Problem(statusCode: 404, title: "Not Found", detail: "No receipt for this order (yet)")
                : Results.Ok(View(r));
        }).WithSummary("The receipt for an order (owner or admin). 404 until the payment has gone through.");

        api.MapGet("/", async (ClaimsPrincipal user, ReceiptsDb db) =>
        {
            var mine = await db.Receipts.AsNoTracking().Where(x => x.CustomerId == UserId(user))
                .OrderByDescending(x => x.IssuedAt).Take(20).ToListAsync();
            return mine.Select(View);
        }).WithSummary("The caller's 20 most recent receipts");
    }

    private static Guid UserId(ClaimsPrincipal user) =>
        Guid.TryParse(user.FindFirstValue("sub"), out var id) ? id : Guid.Empty;

    private static ReceiptView View(Receipt r)
    {
        var lines = JsonSerializer.Deserialize<List<OrderLine>>(r.LinesJson, EventJson.Options) ?? [];
        return new ReceiptView(
            Format.Number(r.Number), r.OrderId, r.Status,
            lines.Select(l => new LineView(l.Sku, l.Name ?? l.Sku, l.Quantity,
                Format.Money(r.Currency, l.UnitPriceCents), Format.Money(r.Currency, l.UnitPriceCents * l.Quantity))).ToList(),
            Format.Money(r.Currency, r.TotalCents), r.PaidAt, r.IssuedAt, r.RefundedAt);
    }
}
