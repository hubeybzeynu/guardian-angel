// The local record of which legal documents were accepted, in which version and when. Written by the setup wizard
// to %LOCALAPPDATA%\FileLink\acceptance.json (per user). Never sent anywhere. Unit-tested.
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace FileLink.Setup;

public sealed record AcceptedDocument(string Name, string Sha256);

public sealed record AcceptanceRecord(string LegalVersion, DateTimeOffset AcceptedAt, string Language, string SetupVersion, IReadOnlyList<AcceptedDocument> Documents)
{
    public static string DefaultPath(string? localAppData = null) =>
        Path.Combine(localAppData ?? Environment.GetEnvironmentVariable("LOCALAPPDATA") ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "AppData", "Local"), "FileLink", "acceptance.json");

    public static string HashText(string text) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(text.Replace("\r\n", "\n")))).ToLowerInvariant();

    public static AcceptanceRecord Create(string legalVersion, string language, string setupVersion, IEnumerable<(string Name, string Text)> docs, DateTimeOffset now)
        => new(legalVersion, now, language, setupVersion, docs.Select(d => new AcceptedDocument(d.Name, HashText(d.Text))).ToList());

    private static readonly JsonSerializerOptions Json = new() { WriteIndented = true };

    public void Save(string path)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        var tmp = path + ".tmp";
        File.WriteAllText(tmp, JsonSerializer.Serialize(this, Json));
        File.Move(tmp, path, overwrite: true);
    }

    public static AcceptanceRecord? Load(string path)
    {
        try { return File.Exists(path) ? JsonSerializer.Deserialize<AcceptanceRecord>(File.ReadAllText(path)) : null; }
        catch (Exception) { return null; }
    }

    /// <summary>True when nothing was accepted yet or the accepted version differs from the current one.</summary>
    public static bool NeedsAcceptance(AcceptanceRecord? existing, string currentVersion)
        => existing == null || !string.Equals(existing.LegalVersion, currentVersion, StringComparison.Ordinal);
}
