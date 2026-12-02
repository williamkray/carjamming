# CarJamming privacy policy

_Last updated: 2026-12-02_

CarJamming is a client for a Jellyfin server that **you** run or choose. It has no accounts, ads,
analytics or tracking of its own, and it does not send data to the developer or to any third party.

**What the app handles, and where it goes**

- **Server address, username and password.** You enter these to sign in. They are sent only to the
  Jellyfin server you entered. The app stores the server address, username and the access token the
  server returns on the car, in Android's account storage, so you stay signed in. The password is not
  stored. Signing out (Settings → Logout) removes them.
- **Your library and playback.** The app requests your music, playlists and album art from your
  server, and reports what you play (start, stop, position) to that server, as Jellyfin clients do.
  Album art and app settings are cached on the car.
- **Diagnostics.** "Upload logs" in Settings sends the app's recent log lines to your own Jellyfin
  server, only when you tap it.

**What the app doesn't do**

No data is sent anywhere other than your Jellyfin server. The app doesn't collect location,
contacts, identifiers for advertising, or usage analytics.

Google Play and your car's operating system may collect information under their own policies.

**Contact**

Questions: open an issue at https://github.com/williamkray/sharkmarmalade/issues.
