---
title: "راستی‌آزمایی انتشار"
seoTitle: "راستی‌آزمایی انتشار: attestation و SBOM | Rahdar"
description: "بررسی کنید که image، فایل jar یا بسته‌ی plugin kit از Rahdar را workflow انتشار همین پروژه ساخته است، و SBOM آن را بخوانید."
---

# راستی‌آزمایی انتشار {#verify-a-release}

هر artifact منتشرشده یک attestation امضاشده دارد که نشان می‌دهد از کجا آمده است. کلیدی از ما برای دانلود وجود ندارد: هر امضا با یک گواهی کوتاه‌مدت ساخته می‌شود که به workflow سازنده‌ی همان artifact داده شده است. این کار از طریق [Sigstore](https://www.sigstore.dev/) انجام می‌شود، پس امضاکننده خود workflow است.

| Artifact | امضا | provenance از نوع SLSA | SBOM از نوع CycloneDX | workflow امضاکننده |
| --- | --- | --- | --- | --- |
| image پایدار (`:<version>`، `:<YYYY.MM>`، `:latest`) | بله | بله | بله، پیوست‌شده به image و به release | `release.yml` |
| jar روی GitHub release | بله | بله، به شکل `.intoto.jsonl` هم | بله، پیوست‌شده به release | `release.yml` |
| image شبانه `:nightly` | بله | بله | بله، پیوست‌شده به image | `nightly.yml` |
| plugin API و Java client روی Maven Central | بله (و GPG) | بله | خیر | `publish-central.yml` |
| `@rahdar/plugin-sdk` و `@rahdar/client` روی npm | بله | بله (npm provenance) | خیر | `release.yml` |

یک انتشار پایدار که پیش از این تفکیک منتشر شده، و jar آن، با `ci.yml` امضا شده است. اگر انتشار از `release.yml` قدیمی‌تر است، نام همان workflow را بدهید.

مخزن همیشه `sudoitir/rahdar` است. دستورهای زیر `release.yml` را به کار می‌برند.

به [GitHub CLI](https://cli.github.com/) (یعنی `gh`) نیاز دارید که با هر حساب GitHub وارد شده باشد.

## image {#the-image}

```bash
V=2026.10.0   # the release you run
gh attestation verify oci://docker.io/sudoit1/rahdar:$V \
  --repo sudoitir/rahdar \
  --signer-workflow sudoitir/rahdar/.github/workflows/release.yml
```

اگر بررسی موفق باشد، `✓ Verification succeeded!` و همچنین commit مبدأ و اجرای workflow مربوط به attestation چاپ می‌شود. با افزودن `--bundle-from-oci`، attestation به‌جای GitHub از Docker Hub خوانده می‌شود؛ attestation کنار خود image ذخیره شده است. برای digest ثابت از `oci://docker.io/sudoit1/rahdar@sha256:…` استفاده کنید.

`:nightly` را `nightly.yml` امضا می‌کند:

```bash
gh attestation verify oci://docker.io/sudoit1/rahdar:nightly \
  --repo sudoitir/rahdar \
  --signer-workflow sudoitir/rahdar/.github/workflows/nightly.yml
```

## jar {#the-jar}

فایل `rahdar-<version>.jar` را از [صفحه‌ی release](https://github.com/sudoitir/rahdar/releases) بگیرید و سپس:

```bash
gh attestation verify rahdar-$V.jar \
  --repo sudoitir/rahdar \
  --signer-workflow sudoitir/rahdar/.github/workflows/release.yml
```

برای بررسی با bundle موجود در صفحه‌ی release، به‌جای مخزن attestation گیت‌هاب، `--bundle rahdar-$V.jar.intoto.jsonl` را اضافه کنید.

## SBOM {#the-sbom}

هر صفحه‌ی release شامل `rahdar-<version>.image.cdx.json` و `rahdar-<version>.jar.cdx.json` است. SBOM مربوط به image یک attestation امضاشده روی خود image هم هست:

```bash
gh attestation verify oci://docker.io/sudoit1/rahdar:$V \
  --repo sudoitir/rahdar \
  --predicate-type https://cyclonedx.org/bom \
  --format json --jq '.[0].verificationResult.statement.predicate' > sbom.cdx.json
```

آن را به اسکنر خود بدهید، مثلاً `grype sbom:sbom.cdx.json`.

## plugin kit {#the-plugin-kit}

jar مربوط به plugin API روی Maven Central را `publish-central.yml` امضا می‌کند:

```bash
curl -fsSLO https://repo1.maven.org/maven2/io/github/sudoitir/rahdar/$V/rahdar-$V.jar
gh attestation verify rahdar-$V.jar \
  --repo sudoitir/rahdar \
  --signer-workflow sudoitir/rahdar/.github/workflows/publish-central.yml
```

برای بسته‌ی npm، در پروژه‌ای که به آن وابسته است:

```bash
npm audit signatures
```

این دستور امضای registry و provenance بسته‌های `@rahdar/plugin-sdk` و `@rahdar/client` را بررسی می‌کند. در صفحه‌ی بسته در npmjs.com هم provenance (مخزن، commit و workflow) دیده می‌شود.

## وقتی راستی‌آزمایی شکست می‌خورد {#when-verification-fails}

`gh attestation verify` با کد خروج غیرصفر تمام می‌شود و دلیلش را می‌گوید. فایلی که بعد از انتشار تغییر کرده digest دیگری دارد، پس هیچ attestation‌ای با آن نمی‌خواند. بسته‌ای که جایی جز workflow انتشار منتشر شده باشد، attestation‌ای از این مخزن ندارد. هیچ‌کدام را اجرا نکنید و [آن را گزارش دهید](https://github.com/sudoitir/rahdar/security/advisories/new).
