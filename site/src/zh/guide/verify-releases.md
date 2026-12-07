---
title: "验证发布包"
seoTitle: "验证发布包：签名证明与 SBOM | Rahdar"
description: "用 gh attestation verify 确认 Rahdar 镜像、jar 或插件套件包确实由本项目的发布工作流构建，并读取镜像和 jar 的 CycloneDX SBOM。"
---

# 验证 Rahdar 发布包 {#verify-a-release}

每个对外发布的制品都带有一份已签名的来源证明（attestation）。我们没有需要你下载的密钥：每份签名都用颁发给构建工作流的短期证书生成，经由 [Sigstore](https://www.sigstore.dev/) 完成，因此签名者就是工作流本身。

| 制品 | 已签名 | SLSA provenance | CycloneDX SBOM | 签名工作流 |
| --- | --- | --- | --- | --- |
| 稳定版镜像（`:<version>`、`:<YYYY.MM>`、`:latest`） | 是 | 是 | 是，附在镜像和 release 上 | `release.yml` |
| GitHub release 上的 jar | 是 | 是，同时提供 `.intoto.jsonl` | 是，附在 release 上 | `release.yml` |
| 每夜镜像 `:nightly` | 是 | 是 | 是，附在镜像上 | `nightly.yml` |
| Maven Central 上的插件 API 和 Java 客户端 | 是（另有 GPG 签名） | 是 | 否 | `publish-central.yml` |
| npm 上的 `@rahdar/plugin-sdk` 和 `@rahdar/client` | 是 | 是（npm provenance） | 否 | `release.yml` |

在拆分出 `release.yml` 之前发布的稳定版及其 jar 由 `ci.yml` 签名。如果 release 早于 `release.yml`，请传入这个工作流名称。

仓库始终是 `sudoitir/rahdar`。下面的命令都以 `release.yml` 为例。

你需要 [GitHub CLI](https://cli.github.com/)（`gh`），并登录任意 GitHub 账号。

## 验证镜像 {#the-image}

```bash
V=2026.10.0   # the release you run
gh attestation verify oci://docker.io/sudoit1/rahdar:$V \
  --repo sudoitir/rahdar \
  --signer-workflow sudoitir/rahdar/.github/workflows/release.yml
```

验证通过时会输出 `✓ Verification succeeded!`，以及这份证明对应的源提交和工作流运行。加上 `--bundle-from-oci` 可以从 Docker Hub 而不是 GitHub 读取证明，它就存放在镜像旁边。如果固定了镜像摘要，请使用 `oci://docker.io/sudoit1/rahdar@sha256:…`。

`:nightly` 由 `nightly.yml` 签名：

```bash
gh attestation verify oci://docker.io/sudoit1/rahdar:nightly \
  --repo sudoitir/rahdar \
  --signer-workflow sudoitir/rahdar/.github/workflows/nightly.yml
```

## 验证 jar {#the-jar}

从 [release 页面](https://github.com/sudoitir/rahdar/releases)下载 `rahdar-<version>.jar`，然后运行：

```bash
gh attestation verify rahdar-$V.jar \
  --repo sudoitir/rahdar \
  --signer-workflow sudoitir/rahdar/.github/workflows/release.yml
```

如果想用 release 页面上的 bundle，而不是 GitHub 的证明存储来校验，请加上 `--bundle rahdar-$V.jar.intoto.jsonl`。

## 读取 SBOM {#the-sbom}

每个 release 页面都提供 `rahdar-<version>.image.cdx.json` 和 `rahdar-<version>.jar.cdx.json`。镜像的 SBOM 同时也是镜像上的一份已签名证明：

```bash
gh attestation verify oci://docker.io/sudoit1/rahdar:$V \
  --repo sudoitir/rahdar \
  --predicate-type https://cyclonedx.org/bom \
  --format json --jq '.[0].verificationResult.statement.predicate' > sbom.cdx.json
```

把它交给你的扫描器即可，例如 `grype sbom:sbom.cdx.json`。

## 验证插件套件 {#the-plugin-kit}

Maven Central 上的插件 API jar 由 `publish-central.yml` 签名：

```bash
curl -fsSLO https://repo1.maven.org/maven2/io/github/sudoitir/rahdar/$V/rahdar-$V.jar
gh attestation verify rahdar-$V.jar \
  --repo sudoitir/rahdar \
  --signer-workflow sudoitir/rahdar/.github/workflows/publish-central.yml
```

npm 包则在依赖它的项目中验证：

```bash
npm audit signatures
```

该命令会检查 `@rahdar/plugin-sdk` 和 `@rahdar/client` 的 registry 签名与 provenance，npmjs.com 的包页面也会显示 provenance（仓库、提交和工作流）。

## 验证失败时 {#when-verification-fails}

`gh attestation verify` 会以非零状态退出并说明原因。release 之后被改动过的文件摘要已经不同，因此没有任何证明与它匹配。不是由发布工作流发布的包，也不会带有来自本仓库的证明。遇到这两种情况，都不要运行该文件，并[上报](https://github.com/sudoitir/rahdar/security/advisories/new)。
