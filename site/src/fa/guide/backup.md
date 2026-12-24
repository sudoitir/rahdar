---
title: "پشتیبان‌گیری و بازیابی"
seoTitle: "پشتیبان‌گیری و بازیابی Rahdar | Rahdar"
description: "چه چیزهایی را نگه دارید، یک دستور برای پشتیبان‌گیری از Rahdar، یک دستور برای بازیابی آن در یک stack خالی، و چاره‌ی گم شدن کلید."
---

# پشتیبان‌گیری و بازیابی {#backup-and-restore}

هرچه Rahdar ذخیره می‌کند در PostgreSQL است، افزونه‌ها و داده‌هایشان هم همین‌طور. پشتیبان دو چیز است که جدا از هم نگه می‌دارید:

- **پایگاه‌داده**، در یک فایل؛
- **کلیدی** که رازهای آن را مهر می‌کند: `SECRET_KEY` در `.env`، یا آنچه [key provider](./configuration.md#secrets-and-key-rotation) شما نگه می‌دارد.

بدون کلید، فایل همه چیز را برمی‌گرداند جز گذرواژه‌های بروکرها و رازهای دیگر، از جمله نسخه‌ی اصلی پیام‌های پوشانده‌شده.

## پشتیبان‌گیری {#back-up}

```bash
scripts/backup.sh deploy/compose/compose.prod.yaml .env
```

Rahdar به کار خود ادامه می‌دهد. اسکریپت فایل `rahdar-<date>-<time>.dump` را می‌نویسد که فقط شما می‌توانید بخوانید، و کامل بودن آن را بررسی می‌کند. برای stack دسترس‌پذیری بالا، نام `compose.ha.yaml` را بدهید.

روی PostgreSQL خودتان یا روی [Kubernetes](./kubernetes.md)، از همان ابزاری استفاده کنید که از پایگاه‌داده‌های دیگرتان پشتیبان می‌گیرد، یا:

```bash
pg_dump -h <host> -U rahdar -Fc rahdar > rahdar.dump
```

## بازیابی {#restore}

اگر Rahdarی که پشتیبان از آن گرفته شده هنوز اجرا می‌شود، آن را متوقف کنید: دو نمونه هر هشدار را دو بار می‌فرستند. سپس با `SECRET_KEY` همان پشتیبان در `.env`:

```bash
scripts/restore.sh deploy/compose/compose.prod.yaml .env rahdar-20270101-030000.dump
```

اسکریپت stackی را که داده دارد نمی‌پذیرد، یا همه چیز را برمی‌گرداند یا هیچ چیز را، Rahdar را اجرا می‌کند و می‌گوید چه چیزی برگشت. نسخه‌ی Rahdar باید همان نسخه‌ی پشتیبان یا تازه‌تر باشد، و نسخه‌ی PostgreSQL هم همین‌طور.

روی PostgreSQL خودتان، در یک پایگاه‌داده‌ی خالی بازیابی کنید و Rahdar را روی آن اجرا کنید:

```bash
pg_restore -h <host> -U rahdar -d rahdar --single-transaction --exit-on-error rahdar.dump
```

CI با هر تغییر در image این کار را تمرین می‌کند: یک نصب را همراه volume آن حذف می‌کند، آن را بازیابی می‌کند، با همان حساب وارد می‌شود و یک بروکر را با گذرواژه‌ی داخل پشتیبان می‌خواند.

## کلید اشتباه {#the-wrong-key}

Rahdar با کلیدی که هیچ‌کدام از رازهای ذخیره‌شده را باز نکند اجرا نمی‌شود. لاگ آن می‌گوید:

```text
Key version 1 of secret provider 'env' is not the key that the stored secrets were sealed with
```

کلید درست را بگذارید و دوباره اجرا کنید. چیزی تغییر نکرده است.

### کلید گم شده است {#the-key-is-lost}

رازها برنمی‌گردند. آنچه مهر نشده برمی‌گردد، مانند کلاسترها، حساب‌ها، تیم‌ها، قانون‌های هشدار و سابقه‌ی audit:

1. کلید تازه‌ای بسازید و نسخه‌ای را به آن بدهید که پایگاه‌داده استفاده می‌کند. اگر کلید هرگز چرخش نداشته، این عدد 1 است: `SECRET_KEY=1=<new key>`. با عدد دیگر، لاگ می‌گوید کدام نسخه کم است. در `.env` مقدار `SECRETS_START_WITHOUT_STORED=true` را بگذارید (بیرون از Compose، متغیر `RAHDAR_SECRETS_START_WITHOUT_STORED`) و Rahdar را اجرا کنید.
2. برنامه‌های احراز هویت و کدهای بازیابی با همان کلید مهر شده‌اند، پس کسی از مرحله‌ی دوم ورود رد نمی‌شود. آن‌ها را حذف کنید؛ گذرواژه‌ها و passkeyها می‌مانند و Rahdar از هر نفر می‌خواهد دوباره برنامه‌ای تنظیم کند:

   ```bash
   docker compose -f deploy/compose/compose.prod.yaml --env-file .env exec postgres psql -U rahdar -d rahdar -c \
     'DELETE FROM local_totp; DELETE FROM local_totp_pending; DELETE FROM local_recovery_code; DELETE FROM local_recovery_key'
   ```

3. وارد شوید و گذرواژه‌ی هر کلاستر و رازهای schema registry، Kafka Connect، کانال‌های اعلان، مقصدهای audit و افزونه‌ها را دوباره وارد کنید. آنچه منتظر تایید بود باید دوباره درخواست شود.
4. متغیر را بردارید و Rahdar را دوباره اجرا کنید.
