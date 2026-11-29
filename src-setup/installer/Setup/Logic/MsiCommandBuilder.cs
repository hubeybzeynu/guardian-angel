// Builds the msiexec command line from the wizard's choices. Pure string logic: unit-tested.
namespace FileLink.Setup;

public static class MsiCommandBuilder
{
    /// <summary>
    /// /qn silent (the wizard is the UI), no automatic reboot, verbose log. Every value is validated first; nothing from the
    /// user is concatenated unchecked.
    /// </summary>
    public static string BuildInstall(string msiPath, SetupOptions o, string legalVersion, DateTimeOffset acceptedAt, string logPath)
    {
        RequireSafe(msiPath, "installer path");
        RequireSafe(logPath, "log path");
        var problem = InstallDirValidator.Validate(o.InstallDir);
        if (problem != null) throw new ArgumentException(problem, nameof(o));
        if (string.IsNullOrWhiteSpace(legalVersion) || legalVersion.Any(c => !(char.IsLetterOrDigit(c) || c is '-' or '.' or '_')))
            throw new ArgumentException("Bad legal version.", nameof(legalVersion));

        static string B(bool v) => v ? "1" : "0";
        return string.Join(' ',
            "/i", Quote(msiPath),
            "/qn", "/norestart",
            "/L*v", Quote(logPath),
            $"INSTALLFOLDER={Quote(InstallDirValidator.Normalize(o.InstallDir))}",
            $"ADD_DESKTOP_SHORTCUT={B(o.DesktopShortcut)}",
            $"ADD_STARTMENU_SHORTCUT={B(o.StartMenuShortcut)}",
            $"ADD_PATH={B(o.RegisterFilelinkCommand)}",
            $"ADD_STARTUP={B(o.StartWithWindows)}",
            $"ADD_CONTEXT_MENU={B(o.ExplorerContextMenu)}",
            $"ADD_CLI={B(o.InstallCli)}",
            $"ACCEPTED_LEGAL_VERSION={legalVersion}",
            $"ACCEPTED_AT={acceptedAt.UtcDateTime:yyyy-MM-ddTHH:mm:ssZ}");
    }

    private static string Quote(string s) => "\"" + s + "\"";

    private static void RequireSafe(string s, string what)
    {
        if (string.IsNullOrWhiteSpace(s) || s.Contains('"') || s.Any(char.IsControl))
            throw new ArgumentException($"Unsafe {what}.");
    }

    public enum Outcome { Success, SuccessRebootRequired, Cancelled, AnotherInstallRunning, Failed }

    /// <summary>Maps msiexec's exit code (or the Win32 error when elevation was declined) to something the person can act on.</summary>
    public static Outcome Interpret(int exitCode) => exitCode switch
    {
        0 => Outcome.Success,
        3010 or 1641 => Outcome.SuccessRebootRequired,
        1602 or 1223 => Outcome.Cancelled,   // 1602 user cancelled, 1223 UAC prompt declined
        1618 => Outcome.AnotherInstallRunning,
        _ => Outcome.Failed,
    };
}
