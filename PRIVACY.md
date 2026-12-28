# Privacy policy: zerohour for Android

Last updated: 2026-12-27

zerohour is a to-do list and countdown app. It does not collect your data, and
nothing you do in it is sent to the developer. There are no accounts, no ads, no
analytics, no tracking and no crash reporting built into the app. (The app does
keep a local error log on your phone; it is described below and is never sent
anywhere by the app.)

## What stays on your device

Your tasks and events (title, notes, and location, with their dates and other
fields), completion history and settings are stored in the app's private storage
on your phone. They are not copied to Google's cloud
backups, and they are not copied to a new phone during Android's setup
transfer either: the app excludes all of its data from both. Uninstalling the
app removes them.

The *location* of a task or event is text you type yourself, such as an address
or an office name. The app never reads your device's location and has no location
permission. It doesn't look the text up on a map or anywhere else.

The app asks for these permissions:

- `INTERNET`: only for sync to your own server (see below).
- `POST_NOTIFICATIONS`: to show reminders. Asked for only when you switch
  reminders on.
- `SCHEDULE_EXACT_ALARM` ("Alarms & reminders"): so a reminder comes at its
  minute. Optional; without it reminders may come up to about an hour late.
- `RECEIVE_BOOT_COMPLETED`: to set the reminder alarms again after the phone
  restarts.

## The local error log

When something goes wrong, such as a crash or a sync that fails, the app writes
a short note to a file in its private storage: the time, the app version, where
it happened, and the technical error text (for a failed sync, this can include
the address of your sync server). The file is kept small: past a fixed
size the oldest entries are deleted. It is never sent anywhere by the app. You
can read it under **Settings, About, Error log**, and it leaves your phone only
if you choose **copy** or **share** there, for example to send it with a bug
report. **clear** deletes it (after asking), and uninstalling the app or clearing
its storage removes it.

## What the app sends over the network

The app contacts only one place, and only if you turn sync on:

**Your own sync server, only if you turn sync on.** Sync is off by default.
When it is on, it runs when you tap **sync now** or pull down on the Tasks or
Events list, and, only if you also switch on **On launch** on the Sync page (off by default), once in the background each
time you open the app. If the server cannot be reached, that sync simply stops
without retrying. The app never syncs on a timer or while it is closed. When
used, it copies your tasks and events (title, notes, and location, with their
other fields) and completion history to the CouchDB server whose address, database name,
username and password you entered. The developer has no access to it. The
address must use `https://`; plain `http://` is not allowed. The server's
certificate is checked against the list of public certificate authorities
built into the app (Mozilla's list), so servers with self-signed certificates
or certificates from a private certificate authority are not supported. Your
password is stored encrypted with a key held in the Android Keystore, never in
plain text, never shown on screen and never written to logs, and it is sent
only to the server you chose. The Keystore key never leaves your phone, so the
encrypted password is useless anywhere else; if it ever cannot be decrypted
(for example after the phone's security settings were reset), the app asks you
to enter it again. Sync is disabled for the sample
(demo) data that debug builds show, so nothing fictional can reach your server.

## Reminders and notifications

Reminders are off until you switch them on. They are worked out on your phone
from your tasks and events and shown by Android's own alarm and notification system. No
reminder, and nothing about when your tasks or events are due, is sent
anywhere. The reminder settings are stored on this phone only and are never
synced. To know which alarms to cancel, the app keeps a list of the alarms it
has set (task and event IDs and times, no titles) in a folder Android never
backs up or copies to a new phone. Reminder notifications show the task's or
event's title and, if it has one, its location. The title is also shown on the
lock screen. The location is left out there if your phone hides sensitive
notification content on the lock screen; if your phone is set to show all
content, the location is shown there too. You choose this in Android's
notification settings.

## Files you export

If a future version writes an export file, it goes only to the location you pick
in Android's file picker. If you pick a cloud folder, that service's policy
applies to the file.

## Links and sharing

The About page has links (privacy policy, source code, store page) and a Share button. These hand an address or a short text to another app that you choose, such as your browser, the Play Store or the share sheet; what that app does with it is covered by its own policy. If the app was installed from Google Play, the Rate button opens the store listing. To decide whether to show that button, the app reads the name of the store that installed it. This stays on your phone.

Settings → About → Open source licenses lists the open source components built into the app. Their license texts are stored in the app and open without any connection.

## Your control

You can edit or delete any task or event at any time, turn sync off, and
uninstall the app. Remove on a reminder deletes the event, like deleting it in
the app (after a second "Yes, remove").

Deleting hides a task or event everywhere, but does not erase it: the app keeps
it on your phone, marked as deleted, so that sync can tell your other devices
about the deletion. With sync on, your own sync server receives that deleted
copy, with all its fields, and keeps it too; the server can also keep earlier
versions of it until the database is compacted. To erase everything for good,
uninstall the app (or clear its storage in Android's settings) and delete the
database on your sync server.

## Google Play

If you installed from Google Play, Google may collect crash and performance data
(Android vitals) under its own policy, depending on your device settings. That
collection is done by Google, not by zerohour.

## Changes and questions

If this policy changes, the new version is published in this file, with its
history in the repository. Questions can be raised as an issue at
https://github.com/shanecuster/zerohour-android/issues.
