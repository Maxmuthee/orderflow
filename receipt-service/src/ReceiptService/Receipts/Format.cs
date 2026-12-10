using System.Globalization;

namespace ReceiptService.Receipts;

public static class Format
{
    /// <summary>KES 5,097.00</summary>
    public static string Money(string currency, long cents) =>
        $"{currency} {(cents / 100m).ToString("N2", CultureInfo.InvariantCulture)}";

    /// <summary>R-001001</summary>
    public static string Number(long number) => $"R-{number:D6}";
}
