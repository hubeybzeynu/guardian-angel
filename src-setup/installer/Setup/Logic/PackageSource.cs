// Where Setup gets the FileLink package (app + command line) from when it is not embedded, and how a download is verified.
// Pure logic, unit-tested. The network code itself lives in SetupWindow (HttpClient).
using System.IO;
using System.Linq;
using System.Security.Cryptography;

namespace FileLink.Setup;

public static class PackageSource
{
    public const string DefaultBase = "https://github.com/hubeybzeynu/guardian-angel/raw/main/";

    /// <summary>Base URL of the package files. FILELINK_SETUP_BASE overrides it (tests, mirrors); only https (or loopback http) is accepted.</summary>
    public static string BaseUrl(string? overrideValue = null)
    {
        var v = (overrideValue ?? Environment.GetEnvironmentVariable("FILELINK_SETUP_BASE"))?.Trim();
        if (string.IsNullOrEmpty(v)) return DefaultBase;
        if (!Uri.TryCreate(v, UriKind.Absolute, out var u)) return DefaultBase;
        var loopback = u.IsLoopback && u.Scheme == Uri.UriSchemeHttp;
        if (u.Scheme != Uri.UriSchemeHttps && !loopback) return DefaultBase;
        return v.EndsWith('/') ? v : v + "/";
    }

    /// <summary>The same public download repository through GitHub's raw host, tried when the first address fails.</summary>
    public const string RawBase = "https://raw.githubusercontent.com/hubeybzeynu/guardian-angel/main/";

    /// <summary>Every place the package may be fetched from, in the order they are tried. An override stands alone.</summary>
    public static IReadOnlyList<string> BaseUrls(string? overrideValue = null)
    {
        var v = (overrideValue ?? Environment.GetEnvironmentVariable("FILELINK_SETUP_BASE"))?.Trim();
        var first = BaseUrl(v);
        if (!string.IsNullOrEmpty(v) && first != DefaultBase) return new[] { first };
        return new[] { DefaultBase, RawBase };
    }

    public static string MsiUrl(string baseUrl) => baseUrl + "FileLink.msi";
    public static string ShaUrl(string baseUrl) => baseUrl + "FileLink.msi.sha256";

    /// <summary>The first 64-hex-character token in the text (a ".sha256" file may also hold a file name), lower-cased; null if none.</summary>
    public static string? ParseSha256(string? text)
    {
        if (string.IsNullOrWhiteSpace(text)) return null;
        foreach (var token in text.Split(new[] { ' ', '\t', '\r', '\n', '*' }, StringSplitOptions.RemoveEmptyEntries))
            if (token.Length == 64 && token.All(Uri.IsHexDigit)) return token.ToLowerInvariant();
        return null;
    }

    public static string Sha256Hex(string path)
    {
        using var f = File.OpenRead(path);
        return Convert.ToHexString(SHA256.HashData(f)).ToLowerInvariant();
    }

    /// <summary>True only when the file's SHA-256 equals the published one.</summary>
    public static bool Matches(string path, string? expectedHex)
        => expectedHex is { Length: 64 } && string.Equals(Sha256Hex(path), expectedHex, StringComparison.OrdinalIgnoreCase);
}
