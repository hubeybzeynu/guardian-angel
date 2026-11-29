FILELINK PRIVACY NOTICE FOR THE WINDOWS APP AND CLI (DRAFT)

*** DRAFT FOR DISCUSSION. NOT LEGALLY REVIEWED. It describes what the current code does; a qualified lawyer
must review it (including GDPR / local-law requirements) before publication. [OPEN] items need a decision. ***

Version: 2026-10-21-draft1

1. Who is responsible
[OPERATOR LEGAL NAME AND CONTACT]. The website's own privacy policy is at https://filelinkpro1.lovable.app/privacy
and is the authority for data held by the online service.

2. What the Software stores on this PC
- Device key: a random identifier in %LOCALAPPDATA%\FileLink\device.json. It is not a secret and lets the App and
  CLI on the same PC appear as one device.
- Room connection and sign-in state: the App keeps a session file under %LOCALAPPDATA%\FileLink (one per server).
  The CLI keeps ~/.filelink.json (room and device token) and ~/.filelink-account.json (account sign-in token).
  These files let you reconnect without signing in again. Anyone who can read your user profile can read them.
- Installer acceptance record: which version of these documents you accepted and when (section 9).
- Installed CLI package: %LOCALAPPDATA%\FileLink\cli (current version and one previous version).

3. What is sent to the FileLink service
Account name; room codes and names; device name, platform and OS description; online status and last-seen time;
file names, sizes, folder structure and file contents you upload or that you or a room member ask your PC to
send; activity-log entries for the room; and, for rooms you open, your IP address as seen by the server, which is
used briefly to limit abuse. Heartbeats are sent regularly while connected.
When a room member uses the screenshot, clipboard or task features, the results pass through the service to the
person who asked for them.

4. AI assistant
If you or a room member use the AI assistant, the text of the request and the results of tools it runs (for
example file listings) are sent from the FileLink server to an AI provider. The server code currently supports
Anthropic and OpenAI. [OPEN: confirm which provider is live, retention terms, and whether users can opt out.]

5. Service providers (website side)
Supabase (database and file storage), Vercel (hosting), Stripe (payments; no card data reaches us), Resend
(security e-mails), Sentry (error reports).

6. What we do not do
We do not sell your data and do not show advertising. The Software is not end-to-end encrypted: transfers use HTTPS
to the service, and the service can technically access stored files. [OPEN: state storage encryption at rest as
provided by Supabase, after confirming.]

7. Retention and deletion
Files stay until you delete them or they pass your plan's version limit. You can download your data and delete
your account from Account & security on the website, which removes your rooms and files. Uninstalling the Software
removes the program files and shortcuts but leaves the per-user files in section 2 so a reinstall keeps your
settings; delete them yourself, or run: filelinkcli.cmd --reset-config (CLI files only).

8. Your rights
[OPEN: rights and request process for your jurisdiction.]

9. Installer acceptance record
When you accept the documents, the installer writes the document version and the date/time to
%LOCALAPPDATA%\FileLink\acceptance.json (and, for an all-users install, to HKLM\SOFTWARE\FileLink\Acceptance). It is
stored only on your PC; it is not sent to us.

10. Changes
If these documents change, a new version number is shown and you will be asked to accept it again when you next
install or update.
