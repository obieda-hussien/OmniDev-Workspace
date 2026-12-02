# Release APK contents audit

OmniDev release already enables R8 minification and resource shrinking.
Treat everything packaged in a public APK, including agent guidance and
`assets/omni-models/`, as distributable, not confidential. Do not ship
keys, private configuration, personal data, or unreleased model weights.

For a built APK, run:

    python3 scripts/audit_release_apk.py path/to/release.apk

The scanner reads ZIP entry metadata only. It reports counts and unpacked
sizes, flags common sensitive filenames, and never prints entry names or
contents. Exit 0 means no filename matches, 1 means possible exposure, and
2 means the input is unreadable or is missing the root manifest. It does not
verify APK signatures, inspect file contents, or prove that secrets are absent.
Android CI reports findings for the four public app flavors without blocking
delivery. The private Admin release path is unchanged.

## BLA evaluation boundary

[BLA](https://github.com/qybaihe/bla) is a separate release-artifact tool, not
an Android runtime dependency. The upstream Android pipeline can rewrite the
unsigned APK and add DEX, native or asset entries. Do not run it in the normal
release or signing job, or provide it with release signing credentials.

If evaluating it separately, use only a disposable APK and test credentials.
Compare against the R8-only build: signature and alignment, package and upgrade
identity, APK size, startup/API 30, packaged model loading, native library
loading, and same-certificate OmniLink. No APK or model should be published
from that experiment. This audit does not integrate or enable BLA.
