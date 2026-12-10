using Microsoft.EntityFrameworkCore;

namespace ReceiptService.Data;

public class ReceiptsDb(DbContextOptions<ReceiptsDb> options) : DbContext(options)
{
    public DbSet<OrderSnapshot> Orders => Set<OrderSnapshot>();
    public DbSet<PaymentRecord> Payments => Set<PaymentRecord>();
    public DbSet<Receipt> Receipts => Set<Receipt>();
    public DbSet<ProcessedEvent> ProcessedEvents => Set<ProcessedEvent>();

    protected override void OnModelCreating(ModelBuilder b)
    {
        b.HasSequence<long>("receipt_numbers").StartsAt(1001);

        b.Entity<OrderSnapshot>(e =>
        {
            e.ToTable("order_snapshots");
            e.HasKey(x => x.OrderId);
            e.Property(x => x.Currency).HasMaxLength(3);
            e.Property(x => x.CustomerEmail).HasMaxLength(254);
            e.Property(x => x.LinesJson).HasColumnType("jsonb");
        });

        b.Entity<PaymentRecord>(e =>
        {
            e.ToTable("payments");
            e.HasKey(x => x.OrderId);
            e.Property(x => x.Status).HasMaxLength(20);
        });

        b.Entity<Receipt>(e =>
        {
            e.ToTable("receipts");
            e.HasKey(x => x.OrderId);
            e.Property(x => x.Number).HasDefaultValueSql("nextval('receipt_numbers')");
            e.HasIndex(x => x.Number).IsUnique();
            // "my receipts, newest first"
            e.HasIndex(x => new { x.CustomerId, x.IssuedAt }).IsDescending(false, true);
            e.Property(x => x.Currency).HasMaxLength(3);
            e.Property(x => x.Status).HasMaxLength(20);
            e.Property(x => x.LinesJson).HasColumnType("jsonb");
        });

        b.Entity<ProcessedEvent>(e =>
        {
            e.ToTable("processed_events");
            e.HasKey(x => x.EventId);
        });
    }
}
