# VitaTube notes

VitaTube is NewPipe (current dev branch) with a custom UI, built from `NewPipe/` on the local git branch `vitatube`.

## Rebuild and install
    .\rebuild.ps1            build current code and install on the connected phone
    .\rebuild.ps1 -Update    first pull the latest upstream NewPipe changes (YouTube fixes)

Uses the portable JDK 21 in `jdk21\`. The phone must have USB debugging on and allow this PC.

## Which app it is
- App id `org.schabi.newpipe.debug`, name VitaTube. It is a separate app from your regular NewPipe (`org.schabi.newpipe`) with its own data.
- It is signed with this PC's Android debug key (`%USERPROFILE%\.android\debug.keystore`). Builds made on this PC update it in place. Building on another PC would need the same key file, or a reinstall (which wipes the app's data).

## Release key (prepared, not used yet)
`keys\vitatube-release.jks` and `keys\keystore.properties` hold a private release key. Do not share or commit them, and back them up somewhere safe. It is not wired into the build yet; switching the installed app to it means uninstalling VitaTube once (export your database and subscriptions from Settings first).

## Replacing the regular NewPipe
Android will not let VitaTube update the regular NewPipe in place (different app id and signing key). To fully switch: use VitaTube for a while, then uninstall the regular NewPipe yourself when you are happy.

## Backups
Settings > Backup and restore > Export database (and Export subscriptions) in the app.
