using Microsoft.IdentityModel.Tokens;

namespace ReceiptService.Auth;

/// <summary>
/// auth-service's public keys from its JWKS endpoint, cached for 10 minutes and refetched
/// early when a token names a key id we have not seen (key rotation needs no restart).
/// </summary>
public sealed class JwksKeys(HttpClient http, IConfiguration config, ILogger<JwksKeys> log)
{
    private readonly string _uri = config["Auth:JwksUri"] ?? throw new InvalidOperationException("Auth:JwksUri missing");
    private readonly Lock _gate = new();
    private IList<SecurityKey> _keys = [];
    private DateTimeOffset _fetchedAt = DateTimeOffset.MinValue;

    public IEnumerable<SecurityKey> Resolve(string? kid)
    {
        var age = DateTimeOffset.UtcNow - _fetchedAt;
        var unknownKid = kid is not null && _keys.All(k => k.KeyId != kid);
        if (age > TimeSpan.FromMinutes(10) || (unknownKid && age > TimeSpan.FromSeconds(30)))
        {
            lock (_gate)
            {
                try
                {
                    _keys = new JsonWebKeySet(http.GetStringAsync(_uri).GetAwaiter().GetResult()).GetSigningKeys();
                    _fetchedAt = DateTimeOffset.UtcNow;
                }
                catch (Exception e)
                {
                    log.LogWarning("could not fetch JWKS from {Uri}: {Error}", _uri, e.Message);
                }
            }
        }
        return _keys;
    }
}
