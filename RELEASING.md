# Releasing Still Time

Two apps ship together from this repo: the phone app (`:app`) and the Wear OS app (`:wear`). They share the
application id `org.comichao.stilltime` and the same release key. Releases go to GitHub (APKs) and Google Play
(app bundles). Read this before touching a version number: Play never forgets a version code.

The application id and the Kotlin package are both `org.comichao.stilltime` since 0.4.0. Earlier ids are
different apps on the device and are not updated by 0.4.0 or later:

| Versions | Application id | Where |
|---|---|---|
| up to 0.2.1 | `dev.pomo` | GitHub (releases deleted) |
| 0.3.0, 0.3.1 | `org.comichao.pomodoro` | GitHub, and a Play app whose closed tracks are paused |
| 0.4.0 and later | `org.comichao.stilltime` | GitHub and Play |

## Version name

`versionName` is `MAJOR.MINOR.PATCH` and is the same for the phone and the watch. It lives in
`app/build.gradle.kts`; `wear/build.gradle.kts` reads it from there. Change it with:

```bash
make bump PART=patch          # or minor, major, or an exact X.Y.Z
```

## Version code

A **plain counter**. `make bump` adds 1 to the phone's `versionCode` in `app/build.gradle.kts`, and that is all you
do. Do not encode dates in it.

| Build | Version code | Example |
|---|---|---|
| Phone (and the watch APK on GitHub) | the counter itself | `4` |
| Watch bundle uploaded to Play | the counter plus 1000 | `1004` |

The watch offset is automatic: `wear/build.gradle.kts` adds 1000 when the bundle is built with `-PplayBundle`.
Play counts version codes across the whole app, so the phone and the watch bundle cannot share one.

Rules:

1. **A code can be used once, ever.** Play keeps every uploaded code, even if you discard the release or the bundle.
   A rebuilt bundle needs a new code.
2. **Codes only go up.** A device is only offered an update whose code is higher than the installed one.
3. **Keep the jump small.** Play flags a code far above the previous one. Counting up by 1 never trips it.
4. The counter carries on across the id changes: `1`-`3` were `dev.pomo`, `4`-`5` were `org.comichao.pomodoro`,
   and `org.comichao.stilltime` starts at `6` (watch `1006`).

### Codes already used in Play (never reuse)

- `org.comichao.stilltime`: `6` and `1006` (0.4.0), `7` and `1007` (0.4.1, uploaded 2026-11-02 to Closed testing - Alpha, phone and Wear OS), `8` and `1008` (0.4.2), `9` and `1009` (0.4.3, uploaded 2026-11-27 to Closed testing - Alpha, phone and Wear OS; drafts, not yet sent for review), `10` and `1010` (0.4.4, uploaded 2026-12-01 to Production, phone and Wear OS; sent for review, which restarted the watch's 1009 Production review; rejected 2026-12-06 for the Wear quality guideline "Missing ongoing activity"), `11` and `1011` (0.4.5, built with R8 and the watch Ongoing Activity; uploaded 2026-12-06 to Production, phone and Wear OS, and sent for review, replacing the rejected 0.4.4 changes). Next free phone code: `12` (watch `1012`).
- `org.comichao.pomodoro` (old app): `4` and `1004` (0.3.0), `5` and `1005` (0.3.1).

Add each code after it is uploaded.

## Releasing

Start with a clean, committed and pushed tree: `make publish` refuses to run otherwise.

1. `make bump PART=patch` (or minor, major).
2. Commit and push.
3. GitHub: run `make publish`. It builds both signed APKs, checks name, code and signing key, and creates the
   `v<versionName>` release with `SHA256SUMS`. The signing variables come from `env.mk`.
4. Google Play: build the bundles through `make`, so the signing variables from `env.mk` are loaded:

   ```bash
   make --eval='bundle: ; $(GRADLE) :app:bundleRelease :wear:bundleRelease -PplayBundle -q' bundle
   ```

   The files are `app/build/outputs/bundle/release/still-time-<version>-release.aab` and
   `wear/build/outputs/bundle/release/still-time-wear-<version>-release.aab`. Copy them to
   `releases/play-upload-<version>/` (hidden from git) before uploading.
5. In Play Console, upload the phone bundle to the phone track and the watch bundle to the Wear OS track
   (switch the form factor at the top of Test and release). Add release notes, start the rollout, and submit from
   Publishing overview.

Play Console notes (learned on netResult):

- **Wear OS must be opted in**, once per app: Test and release > Advanced settings > Form factors > Wear OS must
  show every step done, including "Opt-in to Wear OS and agree to the review policy". Until then watch releases
  stay "Superseded by another release · Not published" and the Wear OS track stays Inactive.
- A bundle Play has already seen cannot be uploaded again; attach it with **Add from library** instead.
- A release can only be discarded while it is the latest on its track.
- Any old build left active on any track counts for Play's target API check. Targets must stay at the current
  minimum (API 36 in 2026).
- New personal accounts need a closed test with 12 opted-in testers for 14 days before production access.

## Don'ts

- Don't reuse a code or guess one: check the list above and Play's bundle explorer.
- Don't pick a version name, code scheme or upload target without agreeing it first.
- Don't put dates in the code or add big offsets.
