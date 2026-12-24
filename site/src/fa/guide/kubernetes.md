---
title: "Kubernetes"
seoTitle: "نصب روی Kubernetes با Helm | Rahdar"
description: "Rahdar را با Helm chart آن روی Kubernetes نصب کنید: دو replica، یک pod محدودشده، و PostgreSQL و کلید رمزنگاری خودتان."
---

# Kubernetes {#kubernetes}

این chart دو replica را اجرا می‌کند که کار را بین خود تقسیم می‌کنند. دو چیز را خودتان می‌آورید و chart هیچ‌کدام را نمی‌سازد: یک PostgreSQL نسخهٔ 18 یا بالاتر، و کلیدی که همهٔ secretهای ذخیره‌شده با آن مهر می‌شوند.

## نصب {#install}

```bash
kubectl create namespace rahdar
kubectl -n rahdar create secret generic rahdar-db \
  --from-literal=username=rahdar --from-literal=password='<the database password>'

openssl rand -base64 32 > kek-1        # keep a copy apart from the database
kubectl -n rahdar create secret generic rahdar-keys --from-file=kek-1=<(tr -d '\n' < kek-1)

helm repo add rahdar https://rahdar.dev/charts
helm install rahdar rahdar/rahdar -n rahdar \
  --set database.url=jdbc:postgresql://postgres.example.com:5432/rahdar \
  --set database.existingSecret=rahdar-db \
  --set secretKey.existingSecret=rahdar-keys \
  --set publicUrl=https://rahdar.example.com
```

::: warning از کلید پشتیبان بگیرید
بدون این کلید هیچ گذرواژهٔ ذخیره‌شدهٔ بروکر دوباره خوانده نمی‌شود، هر پشتیبانی هم که از پایگاه‌داده داشته باشید.
:::

روی یک پایگاه‌دادهٔ تازه، یکی از replicaها گذرواژهٔ یک‌بارمصرف کاربر `admin` را در لاگ می‌نویسد:

```bash
kubectl -n rahdar logs --prefix -l app.kubernetes.io/name=rahdar --tail=-1 | grep password:
```

مجوزهایی که کاربر پایگاه‌داده لازم دارد در [اجرای Rahdar روی PostgreSQL خارجی](/reference/external-database) (انگلیسی) آمده است.

## pod چه کارهایی می‌تواند بکند {#what-the-pod-may-do}

pod با استاندارد امنیتی `restricted` در Kubernetes سازگار است: با کاربر 65532 اجرا می‌شود، فایل‌سیستم ریشه‌اش فقط خواندنی است، هیچ capability ندارد و هیچ توکن service account در آن mount نمی‌شود. آنچه باز می‌کند در یک `emptyDir` قرار می‌گیرد و هرچه باید بماند در PostgreSQL است.

## مقدارهایی که به کارتان می‌آیند {#values}

| مقدار | پیش‌فرض | کاربرد |
| --- | --- | --- |
| `replicaCount` | `2` | تعداد replicaها |
| `database.poolSize` | `16` | اتصال‌های هر replica. مجموع آن‌ها باید کمتر از `max_connections` بماند |
| `secretKey.provider` | `file` | `file` همان Secret را mount می‌کند. `kubernetes` آن را از راه API server می‌خواند، با یک Role فقط برای همان Secret. `vault` به `RAHDAR_SECRETS_VAULT_*` در `extraEnv` نیاز دارد |
| `publicUrl` | ندارد | پیوندهای هشدارها و passkeyها |
| `ingress`، `httpRoute` | خاموش | یک Ingress، یا یک route از Gateway API |
| `networkPolicy.enabled` | `false` | فقط پورت 8080 را باز می‌گذارد، برای peerهای `networkPolicy.from` |
| `image.digest` | ندارد | image دقیق را ثابت می‌کند |
| `extraEnv`، `extraVolumes`، `extraVolumeMounts` | ندارد | هر [تنظیم](./configuration.md) دیگر، و فایل‌هایی مانند truststore |

`helm show values rahdar/rahdar` همهٔ آن‌ها را چاپ می‌کند. مقداری که chart نشناسد رد می‌شود، پس غلط تایپی نادیده نمی‌ماند.

## کلاسترها را در فایل بنویسید {#declare-the-clusters}

Rahdar می‌تواند کلاسترها را از [یک فایل](./configuration.md#clusters-file) ثبت کند. فایل را در یک ConfigMap و گذرواژه‌ها را در یک Secret بگذارید:

```yaml
extraEnv:
  - name: RAHDAR_CLUSTERS_FILE
    value: /etc/rahdar/clusters/clusters.yaml
extraVolumes:
  - name: clusters
    configMap: { name: rahdar-clusters }
  - name: cluster-secrets
    secret: { secretName: rahdar-cluster-secrets }
extraVolumeMounts:
  - { name: clusters, mountPath: /etc/rahdar/clusters, readOnly: true }
  - { name: cluster-secrets, mountPath: /etc/rahdar/secrets, readOnly: true }
```

## Ingress {#ingress}

پراکسیِ جلوی Rahdar نباید `/api/v1/stream` را بافر کند و باید `%2F` را در مسیر بدون تغییر عبور دهد. به session affinity نیازی نیست. [load balancer خودتان](./high-availability.md#your-own-load-balancer) را ببینید.

## ارتقا {#upgrade}

[یادداشت‌های انتشار](https://github.com/sudoitir/rahdar/releases) را بخوانید و مانند [هر ارتقای دیگر](./upgrading.md) از پایگاه‌داده پشتیبان بگیرید. سپس:

```bash
helm repo update
helm upgrade rahdar rahdar/rahdar -n rahdar --reset-then-reuse-values
```

نسخهٔ تازه کنار نسخهٔ قدیمی بالا می‌آید و پایگاه‌داده را به‌روز می‌کند، و تا یک replica تازه آماده نشود هیچ replica قدیمی متوقف نمی‌شود. CI با هر تغییر در image نسخهٔ منتشرشدهٔ قبلی را نصب می‌کند، زیر درخواست‌های پیوسته ارتقا می‌دهد و هیچ درخواست ناموفقی را نمی‌پذیرد.

نسخهٔ chart همان نسخهٔ Rahdar است که نصب می‌کند، بدون صفرهای ابتدایی: انتشار `2027.01.3` همان chart `2027.1.3` است.

## چرخش کلید {#rotate-the-key}

`kek-2` را به Secret اضافه کنید و `kek-1` را نگه دارید. فایل mountشده حدود یک دقیقه بعد به‌روز می‌شود. سپس **Rotate key** را بزنید، همان‌طور که در [چرخش کلید](./configuration.md#rotating-the-key) آمده است.
