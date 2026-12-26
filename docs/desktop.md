# WearLab for Windows (v0.9)

Reads what the phone app has stored and shows it on a large screen. It is read only: nothing can be entered, and nothing is
written into the folder or file that was opened.

## Use
1. Phone: Settings, *Create an encrypted backup*. Bring the `.wlbackup` file to the PC.
2. Start `WearLab.exe`, *Open a backup*, type the password. Dropping the file on `WearLab.exe` works as well, except for some
   file names outside the Windows code page (e.g. some Persian names); the app then says so.
3. Or *Open a folder*: a folder made by `tools/m0.sh <ip:port> phone-backup` (or `backup` for the watch). It also contains the
   research recordings, whose checksums are checked on the page *Data quality*. Signals inside a recording are shown by
   `analysis/viewer.ps1`, not here.

Left and right arrow keys change the day.

## Build
```powershell
.\gradlew.bat :desktop:test :desktop:createDistributable
```
Result: `desktop/build/compose/binaries/main/app/WearLab/` with its own Java runtime (about 130 MB). `:desktop:run` starts it
directly. The app is not code-signed, so Windows SmartScreen may warn on another PC.

## How it stays equal to the phone
`shared/` (screens, charts, model, backup format) and `common/` (analysis) are compiled into both apps. Only the source of the
records differs: Room on the phone, memory on the PC. Tests compare both on the same segments, and the whole chain backup file ->
Windows app with the sample's known results.

## Limits
- The last 370 days are shown; older days are counted on *Data quality* and are contained in the minute table.
- Days are cut in the UTC offset of the newest recording. If the wearer travelled, older days keep that offset.
- Decrypted data and the password stay in memory, but Windows may write memory to its page file.
- CSV tables are not encrypted. Medication names and note texts are left out.
- The settings file (`%APPDATA%\WearLab\settings.properties`) holds language, colours, highest heart rate and the last path.
