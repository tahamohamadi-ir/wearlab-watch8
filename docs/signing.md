# App signing

Both apps are signed with one personal key, stored **outside** this public repository:

    %USERPROFILE%\.wearlab\wearlab.jks
    %USERPROFILE%\.wearlab\keystore.properties   (storeFile, storePassword, keyAlias)

- **Back up that folder** (e.g. a password manager or an encrypted USB stick). If the key is lost, an update can only be
  installed after uninstalling the old app, and uninstalling erases its data.
- Without the folder the build falls back to the machine's debug key, so a fresh clone still builds.
- The first switch from the debug key to this key needs one uninstall on each device. Transfer and verify every session first.
