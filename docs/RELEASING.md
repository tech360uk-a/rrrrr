# Android release process

## Signing (owner-controlled, env-only)

Release signing material is **never** committed and there is no default
keystore path or password in `app/build.gradle.kts`. A signed release requires
all of the following CI/release-environment variables:

| Variable         | Meaning                                  |
|------------------|------------------------------------------|
| `KEYSTORE_PATH`  | Absolute path to the upload keystore     |
| `STORE_PASSWORD` | Keystore password                        |
| `KEY_ALIAS`      | Key alias (defaults to `upload`)         |
| `KEY_PASSWORD`   | Key password                             |

Without `KEYSTORE_PATH`, `assembleRelease`/`bundleRelease` produce an
**unsigned** artifact — useful for R8/compile validation in CI, but it is not a
publishable production release and must never be described as one.

GitHub Actions (`android-ci.yml`) materializes the keystore only when the
`ANDROID_KEYSTORE_BASE64` repository secret is set, and builds a signed AAB
(`bundleRelease`) in that case; otherwise it uploads the unsigned release APK
for validation only.

## Versioning

`VERSION_CODE` / `VERSION_NAME` environment variables override the dev defaults
(`1` / `1.0`). A shipped `versionCode` must never be reused.

## Keystore backup and recovery

1. Generate the upload key once (owner machine, offline):
   `keytool -genkeypair -keystore upload-key.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000`
2. Back up the `.jks` file in at least two encrypted locations (e.g. password
   manager attachment + encrypted offline storage), together with its
   passwords. **Losing the upload key means losing the ability to update the
   app under the same signing identity** (subject to Google Play key recovery
   only if enrolled in it).
3. Share the keystore with CI only as the base64-encoded
   `ANDROID_KEYSTORE_BASE64` secret. Never commit it, never put it in the repo,
   APK resources, logs, or documentation.
4. `.gitignore` blocks `*.jks`, `*.keystore`, `*.p12`, `*.pem`, `*.key`, and
   production env files. The `secret-scan` CI job (gitleaks) enforces this.

## Release checklist

- [ ] CI green on the exact commit (unit + Robolectric + lint + shellcheck + secret scan)
- [ ] Room schemas committed (`app/schemas/`) if the DB version changed
- [ ] Bump `VERSION_CODE`/`VERSION_NAME` via env in the release job
- [ ] Signed AAB built with the owner keystore; verify with
      `jarsigner -verify` / `apksigner verify --print-certs`
- [ ] Install on a real device, enroll with a fresh QR pairing, complete the
      real-SIM acceptance flow in `docs/PRODUCTION_STATUS.md`
- [ ] Keep the debug APK clearly labelled non-production (it uses the debug key)
