# FileLink — Downloads & Releases

**FileLink** moves files between your devices and the cloud, and lets you control your PCs from anywhere.
This repository is the **public download home** for FileLink: installers, packages and release notes only.
The website and app source code live in a separate private repository, where all publishing and updates are done.

🌐 **Website:** https://filelinkhub.vercel.app

## What is FileLink?
- **Rooms** – a private cloud room (code like `2GQHF9`) where you upload, organise and share files, with folders, versions and share links.
- **AI Assistant** – chat with an assistant that can read, create, move, zip and search your room files.
- **PC control** – connect a Windows PC and use File Explorer, PC Setup (CPU, memory, storage, network), Control Center, Terminal and Tasks from any browser or phone.
- **Connectors (MCP)** – connect AI apps such as ChatGPT or Claude to your room so they can upload, download, edit and manage files for you.
- **Transfers** – send files device to device with progress and resume.

## Downloads
| File | What it is |
|---|---|
| `FileLink-Desktop.zip` | The FileLink desktop app for Windows (WPF, .NET 8). Extract and run `FileLink.exe`. |
| `FileLink-Desktop.zip.sha256` | Checksum to verify the download. |
| `FileLink-Setup.zip` | Guided installer: downloads, verifies and installs FileLink (asks for administrator permission once). |
| `FileLink.msi` | Installer package for the desktop app and the `filelinkcli` command. |

Always download the **latest release** from the [Releases page](../../releases) for older versions and release notes.

### Install
1. Download `FileLink-Setup.zip` (easiest) or `FileLink-Desktop.zip` from the latest release.
2. Extract it and open `FileLink-Setup.exe` (or `FileLink.exe`).
3. Sign in or enter your room code.
4. For the command line, open a new Command Prompt or PowerShell and type `filelinkcli` (needs Node.js 18+).

### Verify (optional)
```powershell
(Get-FileHash .\FileLink-Desktop.zip -Algorithm SHA256).Hash
```
Compare it with the value in `FileLink-Desktop.zip.sha256`.

### Updates
The desktop app checks the website's `desktop-version.json` and updates itself from this repository. You can also update by downloading the newest release.

## Releases
Every version has its own release: what changed, the date, and its downloads.
- **Latest release:** Desktop + command line together, and the command line alone.
- **Earlier releases:** the app and the command line were released separately before they were combined.

## How the repositories are organised
- **Private repository** – source code, website, build and publishing. Nothing here is public.
- **This repository (`guardian-angel`)** – public downloads, releases and packages only.

## Support
Open an issue in this repository for download or install problems.

## All features in detail
- **File Explorer** – browse the cloud room and connected PCs; upload, download, rename, move, delete, search, folders, file versions and restore, share links.
- **AI Assistant** – works on room files and PCs: list, read, write, edit, append, zip and unzip, copy and move, bulk actions; shows a run summary with Request / Description / Response.
- **Tasks** – background and in-use jobs with live progress.
- **PC Setup / PC Info** – CPU, memory, uptime, storage drives and network adapters with progress bars.
- **Control Center** – power actions, screenshots, processes, run commands, keyboard and mouse, clipboard, audio listen/speak, per-PC agent version and auto-update status.
- **Devices** – approve or deny new devices, rename, remove.
- **Terminal** – run commands on one or several PCs.
- **Transfers** – device-to-device and cloud transfers with chunked, resumable uploads and checks after upload.
- **Connectors (MCP)** – Free: 1 connector, basic view, 100 calls a day. Pro: all tools, 10,000 calls a day. Extended: unlimited calls. Permission levels, edit permissions, usage log, revoke (new code) and delete with confirmation.
- **Room types** – online, localhost (works with no internet) or your own database, with a password-protected link.
- **Command line** – `filelinkcli`, ships with the desktop installer; also available alone.
- **Desktop app** – native Windows app with the same features as the website.

## Packages
- `FileLink-Desktop.zip` – portable desktop app
- `FileLink-Setup.zip` – guided installer
- `FileLink.msi` – installer package
- Latest release also has Desktop + command line, the command line alone (`filelinkcli`), and the full app source archive.

See [CHANGELOG.md](CHANGELOG.md) for every version from the first to the latest.
