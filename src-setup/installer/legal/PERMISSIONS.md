FILELINK PERMISSIONS (DRAFT)

*** DRAFT. NOT LEGALLY REVIEWED. This lists what the code in this release can do. Features not listed here are
not provided. ***

Version: 2026-10-21-draft1

Installing and connecting FileLink lets other people in a room you join (and the FileLink website pages for that
room) ask this PC to do the things below. Whether each one is allowed depends on your plan, the room, and the
prompt shown on this PC.

WINDOWS APP
- Shared folder: browse, search, read, hash, create and overwrite files, edit text files and make folders. By default
  the shared folder is your whole user profile folder. These file actions do NOT ask you first.
- Running tasks: list processes (listing only).
- System information: computer name, OS version, hardware and usage statistics.
- Screenshots of your screen. [OPEN: whether the approval prompt is on by default.]
- Clipboard: read, write and view recent clipboard history. These do NOT ask you first.
- Remote mouse and keyboard control: each request asks you first.
- Power actions (lock, sleep, restart, shut down, log out): shut down, restart, sleep and log out ask you first.
- Running PowerShell/cmd commands: each request asks you first.
- Not supported by the App yet: camera capture and screen recording.
- Registering the "FileLink-Agent" Windows service for always-on connection (needs administrator approval and
  only if you click Install Agent Service).

COMMAND-LINE TOOL (CLI)
- The same file, task, system, screenshot and clipboard features through the background agent.
- Running commands: OFF by default. It is turned on only by starting the CLI with --shell. Background-agent mode
  (--agent) does NOT turn it on by itself. Do not add --shell on a PC you do not want a room member to be able to
  run commands on.
- Reconnecting automatically every 10 seconds when the connection drops.

INSTALLER OPTIONS (you choose; all optional)
- Desktop and Start Menu shortcuts.
- "filelink" command: adds the install folder to PATH and registers "filelink" for Win+R / the Start search.
- Start with Windows: starts FileLink in the background when you sign in.
- Explorer right-click entry: "Send with FileLink" for files and folders. It only starts FileLink with the selected
  path; nothing is sent until you confirm.
- Administrator permission: requested once to install under Program Files. Not needed to run FileLink or to install
  the CLI (the CLI installs per user).

REMOVING PERMISSIONS
Disconnect from the room in the App or CLI, or uninstall from Windows Settings > Apps. Removing a device in the
website's Devices tab ends its session.
