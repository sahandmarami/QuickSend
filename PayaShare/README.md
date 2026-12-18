# PayaShare / پایا شیر

<div dir="rtl">

**پایا شیر** یک برنامه انتقال فایل کاملاً **آفلاین** بین دو گوشی اندرویدی است — بدون اینترنت، بدون سرور، بدون خراب شدن فایل‌ها.

## دانلود APK

- آخرین نسخه: [Releases](../../releases) — فایل `PayaShare-v1.0.apk`
- یا مستقیم از ریپو: [`apk/PayaShare-v1.0.apk`](apk/PayaShare-v1.0.apk)

## قابلیت‌ها

- **انتقال عکس، ویدیو، موزیک و هر فایل دیگری** بدون تغییر در فایل (byte-for-byte)
- **انتقال APK برنامه‌های نصب‌شده + دیتای بازی‌ها و برنامه‌ها** (`Android/data` و `Android/obb`) — مثلاً پابجی با دیتای ~۱۰ گیگابایتی‌اش، نه فقط APK پنجاه مگی
- **صفر مصرف اینترنت**: همه انتقال‌ها روی Wi-Fi Direct / بلوتوث / هات‌اسپات محلی انجام می‌شود
- **موتور کوییک‌شیر (Google Nearby Connections)** برای گوشی‌های دارای سرویس‌های گوگل + **موتور جایگزین (Direct Wi-Fi / هات‌اسپات)** برای بقیه گوشی‌ها — هر دو موتور همزمان فعال هستند و هر دستگاهی که پیدا شود وصل می‌شود
- **نصب خودکار APK** در گوشی مقصد و **بازگردانی دیتا** در پوشه درست
- **دوزبانه**: فارسی و انگلیسی (سوییچ داخل برنامه)
- **دسترسی‌ها به صورت داخلی**: هر جای برنامه که به اجازه نیاز باشد، یک دیالوگ «بله/نه» نمایش داده می‌شود و با یک تپ به صفحه مربوطه هدایت می‌شوید
- نوار پیشرفت زنده، بررسی فضای خالی مقصد، لغو انتقال

## نحوه استفاده

1. هر دو گوشی برنامه را نصب کنند.
2. گوشی گیرنده: تب **دریافت** — گوشی قابل شناسایی می‌شود و وقتی گوشی فرستنده درخواست اتصال بدهد، دیالوگ «اجازه می‌دهید؟» می‌آید.
3. گوشی فرستنده: تب **ارسال** یا **برنامه‌ها و دیتا** — دستگاه‌های اطراف خودکار پیدا می‌شوند؛ روی دستگاه مقصد بزنید و فایل‌ها یا برنامه‌ها را انتخاب و ارسال کنید.
4. در مقصد: دکمه **نصب** برای APK و بعد دکمه **بازگردانی دیتا**.

## جدول پشتیبانی انتقال دیتای بازی‌ها

| نسخه اندروید | خواندن/نوشتن Android/data و obb | روش |
|---|---|---|
| ۸ تا ۱۰ | کامل | دسترسی مستقیم (ذخیره‌سازی قدیمی) |
| ۱۱ و ۱۲ | کامل | SAF: یک بار پوشه Android/data را با «Use this folder» اجازه بدهید |
| ۱۳ به بالا | محدود | گوگل دسترسی SAF به این پوشه‌ها را مسدود کرده؛ اگر دستگاه اجازه دهد مستقیم کار می‌کند، وگرنه فقط APK منتقل می‌شود |

> توجه: محدودیت اندروید ۱۳+ سیاست خود گوگل است و هیچ برنامه‌ای بدون روت/شیزوکو نمی‌تواند از آن عبور کند.

## دسترسی‌ها و دلیلشان

| دسترسی | دلیل |
|---|---|
| Bluetooth (SCAN/CONNECT/ADVERTISE) | پیدا شدن گوشی‌ها با Nearby Connections |
| Wi-Fi state | انتقال روی Wi-Fi Direct |
| All Files Access | خواندن دیتای بازی‌ها + ذخیره فایل‌ها در Download |
| Install unknown apps | نصب APK دریافتی |
| INTERNET | فقط برای سازگاری با کتابخانه‌های سیستمی گوگل — **هیچ داده‌ای از طریق اینترنت منتقل نمی‌شود** |

## ساخت از سورس

```bash
./gradlew :app:assembleRelease
```

- JDK 17 + Android SDK 34 لازم است.
- کلید امضای توسعه در `keystore/paya.keystore` (رمز در `app/build.gradle.kts`). برای انتشار عمومی کلید خودتان را بسازید.

## معماری

- `TransferEngine.kt`: موتور Nearby (کوییک‌شیر) + موتور TCP/UDP جایگزین + پروتکل انتقال (Manifest → Header → File → ACK)
- `DataAccess.kt`: اندازه‌گیری و بسته‌بندی (zip چندبخشی ۳ گیگابایتی) و بازگردانی دیتای برنامه‌ها با ۳ روش دسترسی
- `Session.kt`: وضعیت مشترک انتقال
- UI: Material 3 + RTL + فارسی/انگلیسی

## امنیت

- هیچ داده‌ای به اینترنت نمی‌رود؛ هیچ سروری وجود ندارد.
- کلید امضای داخل ریپو فقط یک کلید توسعه است — برای انتشار، کلید خودتان را بسازید.

</div>

---

**PayaShare** is a fully **offline** file transfer app for Android — no internet, no server, no corrupted files.

## Download APK

- Latest build: [Releases](../../releases) — `PayaShare-v1.0.apk`
- Or directly from the repo: [`apk/PayaShare-v1.0.apk`](apk/PayaShare-v1.0.apk)

## Features

- Transfer photos, videos, music and any file **without any modification**
- Transfer **installed APKs + app/game data** (`Android/data` and `Android/obb`) — e.g. PUBG with its ~10 GB of data, not just the 50 MB APK
- **Zero internet usage**: everything goes over Wi-Fi Direct / Bluetooth / local hotspot
- **Quick Share engine (Google Nearby Connections)** for phones with Google services + **fallback engine (Direct Wi-Fi / hotspot)** for the rest — both run simultaneously
- **Auto APK installation** on the receiver + **one-tap data restore**
- **Bilingual**: Persian & English (in-app switch)
- **In-app permission flow**: yes/no dialogs everywhere, one tap away from the exact screen
- Live progress bars, free-space checks on both sides, cancel support

## App-data support by Android version

| Android | Android/data + obb access | How |
|---|---|---|
| 8–10 | Full | Direct file access (legacy storage) |
| 11–12 | Full | SAF: grant the Android/data folder once with "Use this folder" |
| 13+ | Limited | Google blocks SAF for these folders; works only if the ROM allows direct access, otherwise APK-only |

## Build from source

```bash
./gradlew :app:assembleRelease
```

Requires JDK 17 + Android SDK 34. The dev signing key lives in `keystore/paya.keystore` (password in `app/build.gradle.kts`) — replace it with your own key for production.

## License

MIT
