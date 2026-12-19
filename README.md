# QuickSend / کوییک‌سند

<div dir="rtl">

## نسخه جدید: PayaShare (پایا شیر) v1.0 — با انتقال دیتای بازی‌ها

**نسخه‌ی جدید همین برنامه با نام «پایا شیر» منتشر شد** با قابلیت اصلی جدید: **انتقال دیتای بازی‌ها و برنامه‌ها** — یعنی مثلاً پابجی به‌همراه ~۱۰ گیگ دیتاش منتقل می‌شود، نه فقط APK پنجاه مگی؛ در مقصد هم APK نصب و دیتا در پوشه‌ی درست بازگردانی می‌شود.

### 📲 دانلود مستقیم (یک کلیک) — Direct download

| لینک | توضیح |
|---|---|
| **[دانلود PayaShare v1.2 (APK) — آخرین نسخه](https://github.com/sahandmarami/QuickSend/releases/download/v1.2/PayaShare-v1.2.apk)** | دانلود مستقیم — با باز کردن این لینک فایل همان‌جا دانلود می‌شود |
| [صفحه‌ی Releases](https://github.com/sahandmarami/QuickSend/releases/tag/v1.2) | لیست تغییرات نسخه ۱.۲ |

**نسخه ۱.۲:** همه‌ی برنامه‌های نصب‌شده حالا در تب «برنامه‌ها» نمایش داده می‌شوند (قبلاً فقط سیستمی‌ها می‌آمدند) + رفع بی‌عملکردی دکمه‌ها + کلید نمایش برنامه‌های سیستمی کار می‌کند + رابط کاربری بهبود یافت.
اگر لینک بالا در مرورگر گوشی باز نشد، اول [صفحه‌ی Releases](https://github.com/sahandmarami/QuickSend/releases/tag/v1.2) را باز کنید و روی فایل `PayaShare-v1.2.apk` در بخش **Assets** بزنید.
[نسخه قبلی v1.1](https://github.com/sahandmarami/QuickSend/releases/tag/v1.1)
| [صفحه‌ی Releases](https://github.com/sahandmarami/QuickSend/releases/tag/v1.1) | همه‌ی نسخه‌ها و لیست تغییرات |

**نسخه ۱.۱:** رابط کاربری جدید به سبک SHAREit + رفع کرش بخش «برنامه‌ها» + انتقال دیتای بازی‌ها.
اگر لینک بالا در مرورگر گوشی باز نشد، اول [صفحه‌ی Releases](https://github.com/sahandmarami/QuickSend/releases/tag/v1.1) را باز کنید و روی فایل `PayaShare-v1.1.apk` در بخش **Assets** بزنید.
- سورس کامل نسخه‌ی جدید: پوشه‌ی [`PayaShare/`](PayaShare/)

### تغییرات نسخه ۱.۱
- رابط کاربری کاملاً بازطراحی شد به سبک SHAREit: هدر گرادیانی آبی-بنفش، دایره‌های بزرگ ارسال/دریافت، کارت‌های سفید، آیکون‌های رنگی دسته‌بندی‌ها و بندانگشتی واقعی عکس‌ها و ویدیوها
- رفع کرش بخش «برنامه‌ها و دیتا»: آیکون برنامه‌ها به‌صورت بیت‌مپ کوچک ۹۶×۹۶ لود می‌شود (قبلاً لود آیکون‌های کامل باعث OutOfMemory و بسته‌شدن برنامه می‌شد) + largeHeap فعال شد
- بررسی فضای خالی، لغو انتقال و نوار پیشرفت مثل قبل کار می‌کنند
- قابلیت‌های جدید نسبت به کوییک‌سند:
  - انتقال `Android/data` و `Android/obb` بازی‌ها و برنامه‌ها (zip چندبخشی + بازگردانی خودکار)
  - موتور جایگزین (Direct Wi-Fi / هات‌اسپات) برای گوشی‌های بدون سرویس‌های گوگل — هر دو موتور همزمان فعال‌اند
  - بررسی فضای خالی مقصد قبل از ارسال، لغو انتقال، نوار پیشرفت زنده
  - پشتیبانی کامل از اندروید ۸ تا ۱۲ برای دیتا؛ روی اندروید ۱۳+ (محدودیت خود گوگل) فقط اگر دستگاه اجازه‌ی دسترسی مستقیم بدهد

## انتقال سریع فایل بین گوشی‌ها — بدون هیچ مصرف اینترنت

کوییک‌سند یک برنامه‌ی اندروید برای انتقال عکس، ویدیو، آهنگ و **برنامه‌های نصب‌شده (APK)** از گوشی به گوشی است.
از **موتور Quick Share گوگل (Nearby Connections API)** استفاده می‌کند: کشف دستگاه با بلوتوث کم‌مصرف و انتقال با Wi-Fi Direct — کاملاً آفلاین.

### ویژگی‌ها
- **صفر مصرف اینترنت** — برنامه حتی مجوز `INTERNET` ندارد (در فایل Manifest بررسی کنید!)
- انتقال **بدون دستکاری فایل** — بیت‌به‌بیت + بررسی سلامت فایل با SHA-256 بعد از هر انتقال
- ارسال **APK برنامه‌های نصب‌شده** و نصب مستقیم داخل برنامه با `PackageInstaller` (مشکل نصب‌نشدن APK در زاپیا حل شده)
- سرعت بالا: ۳۰ تا ۵۰ مگابیت بر ثانیه عملی (خیلی بیشتر از بلوتوث خالی)
- **دوزبانه**: فارسی و انگلیسی (قابل تغییر داخل برنامه)
- **درخواست دسترسی داخل خود برنامه**: هر دسترسی با دیالوگ «بله/خیر» درون‌برنامه‌ای پرسیده می‌شود
- فایل‌های دریافتی در `Download/QuickSend` ذخیره می‌شوند؛ عکس‌ها و ویدیوها خودکار در گالری ظاهر می‌شوند

### نصب
1. فایل `QuickSend-v1.0.0.apk` را از بخش [Releases](../../releases) دانلود کنید (یا از پوشه‌ی `apk/` همین ریپو).
2. فایل را باز کنید. اگر اندروید اجازه‌ی نصب خواست، گزینه‌ی «نصب برنامه‌های ناشناس» برای کوییک‌سند را فعال کنید (تنها موردی که اندروید اجازه نمی‌دهد داخل خود برنامه انجام شود).
3. روی هر دو گوشی نصب کنید؛ یکی **ارسال** و دیگری **دریافت** را بزند و از لیست دستگاه‌های نزدیک همدیگر را انتخاب کنند.

### الزامات
- اندروید ۷ به بالا (API 24+)
- سرویس‌های Google Play (برای Nearby Connections)

### معماری انتقال
| مرحله | فناوری | مصرف اینترنت |
|---|---|---|
| پیدا کردن گوشی مقابل | BLE (بلوتوث کم‌مصرف) | ندارد |
| اتصال و انتقال فایل | Wi-Fi Direct | ندارد |
| نصب APK دریافتی | PackageInstaller | ندارد |

</div>

---

## Fast file transfer between phones — zero internet usage

QuickSend is an Android app that transfers photos, videos, music and **installed apps (APKs)** from phone to phone.
It uses **Google's Quick Share engine (Nearby Connections API)**: BLE for device discovery, Wi-Fi Direct for the transfer — fully offline.

### Features
- **Zero internet usage** — the app does not even hold the `INTERNET` permission (check the manifest!)
- **Bit-perfect transfers** — SHA-256 integrity check shown after every file
- Send **APKs of installed apps** and install them in-app via `PackageInstaller` (fixes Zapya's "APK won't install" problem)
- High speed: practical 30–50 Mbps over Wi-Fi Direct
- **Bilingual**: Persian and English (switchable in-app)
- **In-app permission flow**: every permission is asked with an in-app Yes/No dialog
- Received files go to `Download/QuickSend`; photos/videos appear in the gallery automatically

### Install
1. Download `QuickSend-v1.0.0.apk` from [Releases](../../releases) (or the `apk/` folder).
2. Open it; if Android asks, enable "Install unknown apps" for QuickSend (the only permission Android forces through Settings).
3. Install on both phones; tap **Send** on one and **Receive** on the other, then pick each other from the nearby-devices list.

### Requirements
- Android 7.0+ (API 24)
- Google Play services (for Nearby Connections)

### Transfer architecture
| Stage | Technology | Internet |
|---|---|---|
| Finding the other phone | BLE (Bluetooth Low Energy) | none |
| Connecting & file transfer | Wi-Fi Direct | none |
| Installing received APK | PackageInstaller | none |

### Build
```bash
./gradlew assembleRelease   # or: gradle assembleRelease
```

MIT License.
