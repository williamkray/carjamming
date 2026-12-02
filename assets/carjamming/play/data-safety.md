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

## Other declarations
- Ads: **No ads.**
- App access: login required. Provide reviewers a demo Jellyfin server URL and credentials
  (e.g. a small public demo server), or Play may reject the review.
- Content rating: questionnaire → Music player, no user-generated content shared, no violence etc.
  (expect "Everyone"/PEGI 3).
- Target audience: 18+ (avoids the families policy; it's a driver-facing app).
- Government / financial / health features: none.
