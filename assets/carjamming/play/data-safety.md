# Play Console: App content answers (public build)

These apply to the **public** flavor (`org.jobmachine.carjamming`), which contains no telemetry SDK.

## Data safety
- Does the app collect or share user data? **No.**
  The only data leaving the device goes to the Jellyfin server the user chooses and controls
  (sign-in, library requests, playback reports). The developer receives nothing. If Play's reviewer
  disagrees, the fallback is to declare *App activity → "App interactions"* and *Personal info →
  "User IDs"* as **collected, not shared, required, processed for app functionality**, encrypted in
  transit when the server uses HTTPS.
- Is data encrypted in transit? **Yes, when the server uses HTTPS** (the app also allows plain HTTP
  for LAN servers, so say "No" if Play asks whether *all* data is encrypted).
- Can users request deletion? Not applicable (no data collected); signing out removes local data.

## Foreground service (FOREGROUND_SERVICE_MEDIA_PLAYBACK)
- Task: **Media playback** only.
- Description: "CarJamming is a music player for Android Automotive OS. The foreground service plays
  audio streamed from the user's Jellyfin server, so playback continues while the user uses other
  apps (navigation, phone) or the screen shows something else. It starts when the user plays music
  and stops when playback stops."
- Video: `foreground-service-media-playback.mp4` (48 s, emulator): start an album, go to the home
  screen and into Settings, return; the media card and position show playback never stopped.
  Play asks for a link: use the file's GitHub URL, or upload it to YouTube/Drive (unlisted).

## Other declarations
- Ads: **No ads.**
- App access: login required. Instructions for reviewers (verified on the emulator, 2026-12-02):
  > Server: https://demo.jellyfin.org/stable — Username: demo — Password: (leave empty).
  > This is the Jellyfin project's public demo server. Its music library is small and the
  > "Latest" tab is empty on it; open "Random" or "Playlists" to browse and play music.
- Content rating: questionnaire → Music player, no user-generated content shared, no violence etc.
  (expect "Everyone"/PEGI 3).
- Target audience: 18+ (avoids the families policy; it's a driver-facing app).
- Government / financial / health features: none.
