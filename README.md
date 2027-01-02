# TV Remote

An app for Android and iPhone that replaces a lost TV remote over Wi-Fi. It finds the TV, works out which system it runs, and pairs once.

| TV system | How it connects |
| --- | --- |
| Google TV / Android TV | Same protocol as the Google TV app; type the code shown on the TV |
| webOS | Choose Allow on the TV |
| Roku | No pairing |
| Plain Android, Fire TV | Needs network debugging switched on in the TV's developer options |
| VIDAA | Not supported; the app points to VIDAA's own free remote |

- `app/src/main/java/.../core` is the engine, plain Java with no libraries.
- `app/src/main/assets/index.html` is the screen, shared by both apps.
- `ios` is the iPhone app: the same engine in Swift.
- `tools/fake_tv.py` is a pretend TV; `tools/test_core.py` and `tools/e2e.py` test against it.

Protocol details were checked against the open-source projects androidtvremote2, aiowebostv and adb_shell.
