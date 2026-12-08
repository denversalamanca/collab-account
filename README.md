# ColabMulti (revised source)

Android app source for an eight-window Google Colab workspace.

## Included fixes
- Adds Android document picker support for HTML file input / Colab upload flows.
- Adds a system-browser shortcut for Colab because Google OAuth sign-in is blocked in embedded WebViews.
- Tracks the most recently touched WebView so Back navigates that window when possible.
- Keeps the existing independent WebView profile approach when the installed Android System WebView supports `MULTI_PROFILE`.

## Important limitations
- Google OAuth cannot be made to work by changing the WebView user-agent. Google blocks OAuth in embedded WebViews. The Chrome shortcut opens Colab in the external browser, but Chrome's cookies are not shared with the app's isolated WebView profiles. Therefore, external sign-in does **not** automatically sign the eight in-app windows in.
- Separate in-app accounts require an Android System WebView version that supports the AndroidX WebKit `MULTI_PROFILE` feature. The app displays a warning if it is unavailable.
- A foreground service / wake lock can reduce Android process suspension, but cannot prevent Google Colab server-side idle timeouts, runtime disconnections, quotas, or account restrictions.
- Eight simultaneous notebook pages can exceed available RAM on some phones.

## Build
Open this folder in Android Studio (Hedgehog or newer), allow Gradle sync, then Build > Build Bundle(s) / APK(s) > Build APK(s).

The source ZIP was inspected and edited here, but an Android SDK/device build-and-run test was not available in this environment. Treat the APK as unverified until built and tested on the target phone.
