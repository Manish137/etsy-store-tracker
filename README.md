# Etsy Store Tracker (Tracky)

Daily tracker for the CedarSparrowPrints Etsy shop: visits, views, orders, revenue,
per-listing traction, Meta Ads spend (daily / campaign / all-time) and Etsy Ads spend.

## What's here

- `app/` — Android WebView app ("Etsy Store Tracker") that opens the hosted tracker
  page and answers its login prompt automatically.
  - `src/shop/stillambitious/tracky/MainActivity.java` — the whole app
  - `AndroidManifest.xml`, `assets/error.html` — offline/error screen
  - `build-apk.sh` — builds and signs the APK (needs a local debug keystore;
    the keystore and the built APK are NOT in this repo)
- `hosted/` — the tracker page served at https://track.stillambitious.shop/
  - `index.html` — the mobile page
  - `data.json` — the latest daily snapshot the page renders
- `deploy/` — Hostinger API deploy helpers used to publish the page and refresh
  its data (DNS + Docker container on the VPS).

## Notes

- The hosted page is protected by a login. The app source in this repo carries a
  placeholder (`AUTH_PASS = "YOUR_TRACKER_PASSWORD"` in `MainActivity.java`) —
  put your own page password there before building. The live password is never
  committed to this repository.
- Data is refreshed once every morning by the Tracky daily run.
