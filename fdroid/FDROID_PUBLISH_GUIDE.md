# راهنمای کامل و واقعی انتشار MariaRay در F-Droid

این راهنما هم کارهایی که داخل **ریپازیتوری خودت** پیاده‌سازی شده را نشان می‌دهد و هم دقیقاً می‌گوید در **ریپازیتوری رسمی F-Droid (`fdroiddata`)** چه اتفاقی می‌افتد و چه کارهایی باید انجام دهی.

---

## ۱. چیزهایی که الان داخل ریپازیتوری آماده شده
- **`fastlane/metadata/android/`** (استاندارد رسمی F-Droid برای عنوان، توضیح کوتاه، توضیح کامل و Changelog):
  - `en-US/` (انگلیسی — پیش‌فرض جهانی)
  - `ar/` (عربی)
  - `fa/` (فارسی)
  - *(پیشنهاد: قبل از ثبت نهایی، آیکون و اسکرین‌شات‌ها را هم در `fastlane/metadata/android/en-US/images/` بگذار: `icon.png` و `phoneScreenshots/1.png` تا `4.png`.)*
- **`fdroid/com.mariaray.app.yml`** — فایل Recipe آماده برای ارسال به `fdroiddata` (فقط `YOUR_USER/YOUR_REPO` و تگ نسخه را جایگزین کن).

---

## ۲. حقیقت مهم درباره همین پروژه قبل از ارسال به F-Droid رسمی
سرورهای بیلد رسمی **F-Droid** قوانین سخت‌گیرانه‌ای دارند: **آفلاین بیلد می‌کنند، کلید امضای خودشان را می‌زنند، و هیچ فایل باینری از پیش‌ساخته‌شده (`.so` / `.aar` دانلودی) قبول نمی‌کنند.**

موارد واقعی که در همین ریپو قبل از تایید F-Droid رسمی باید حل شوند:
1. **فایل `LICENSE` در ریشه ریپو:** الان موجود نیست. باید یک لایسنس متن‌باز رسمی (مثل `GPL-3.0-or-later` یا `MIT` یا `Apache-2.0`) به ریشه پروژه اضافه کنی.
2. **دانلود باینری در `app/build.gradle.kts` (`ensureArm64Cores`):** این تسک در زمان بیلد `libsingbox.so` و `libxray.so` را از GitHub دانلود می‌کند. برای F-Droid رسمی باید سورس **sing-box** و **Xray-core** در `prebuild:` با **Go + NDK** کامپایل شوند و `-PskipLocalCoreDownload=true` پاس داده شود.
3. **پکیج `hevtunnel:1.0.1`:** چون به‌صورت باینری آماده (AAR) اضافه شده، تیم F-Droid ممکن است درخواست کند از سورس ساخته شود.
4. **خطوط `signingConfigs` در `app/build.gradle.kts`:** خواندن مستقیم فایل‌های `keystore/mariaray-*.txt` روی سرور F-Droid که آن فایل‌ها را ندارد باعث خطای Gradle می‌شود؛ در برنچ انتشار F-Droid باید امن‌سازی شوند (`takeIf { it.exists() }`).
5. **شفافیت `AntiFeatures`:** به‌خاطر استفاده از APIهای خارجی (نرخ زنده ارز، رله‌های Nostr) و وجود اشتراک پولی اختیاری، تگ‌های `NonFreeNet` و `NonFreeAdd` داخل `com.mariaray.app.yml` تعریف شده‌اند تا رد نشوی.
6. **کلید خصوصی و `wallets.txt`:** هرگز کلید خصوصی (`NOSTR_ISSUER_PRIVKEY_HEX` یا `keystore/`) را در ریپازیتوری عمومی پابلیک قرار نده!

> **اگر می‌خواهی سریع و بدون معطلی (همین هفته) اپ روی F-Droid نصب شود:**
> دو راه بسیار سریع‌تر وجود دارد:
> - **گزینه A — IzzyOnDroid:** APK امضاشده را در **GitHub Releases** منتشر می‌کنی و درخواست ثبت می‌دهی (`https://apt.izzysoft.de/fdroid/`). IzzyOnDroid دیگر نیازی به کامپایل آفلاین سورس ندارد (فقط اسکن امنیتی می‌زند و مستقیم از Releases تو می‌گیرد).
> - **گزینه B — ریپازیتوری F-Droid شخصی (روی GitHub Pages):** با ابزار `fdroidserver` یا اکشن آماده گیت‌هاب، یک لینک ریپو می‌سازی؛ کاربران فقط یک لینک را در اپ F-Droid اضافه می‌کنند و آپدیت‌ها را خودکار می‌گیرند!

---

## ۳. دقیقاً چه اتفاقاتی در ریپازیتوری رسمی F-Droid (`fdroiddata`) می‌افتد؟
1. **ساخت اکانت GitLab** و Fork کردن ریپازیتوری:
   `https://gitlab.com/fdroid/fdroiddata`
2. **اضافه کردن فایل Recipe:**
   فایل `fdroid/com.mariaray.app.yml` را در مسیر زیر کپی کن:
   `metadata/com.mariaray.app.yml`
   و مقادیر `YOUR_USER/YOUR_REPO`، `commit`، `versionName`، `versionCode` و دستورات `prebuild:` ساخت هسته‌ها از سورس را کامل کن.
3. **تست محلی (پیشنهادی):**
   ```bash
   fdroid lint com.mariaray.app
   fdroid build -v -l com.mariaray.app
   ```
   اگر هر مشکلی (کتابخانه غیرآزاد، دانلود اینترنتی در بیلد، فایل باینری) باشد همین‌جا دقیق گزارش می‌دهد.
4. **ثبت Merge Request (MR):**
   تغییرات را در Fork خودت Push کن و یک **Merge Request** به `fdroid/fdroiddata` بزن.
5. **چه اتفاقی بعد از ثبت MR می‌افتد؟**
   - ربات CI رسمی F-Droid به‌صورت خودکار اپ را روی کانتینر تمیز و آفلاین بیلد و اسکن می‌کند (`fdroid scanner`).
   - یک Maintainer واقعی ریپو را بررسی می‌کند و اگر درباره `AntiFeatures`، `LICENSE` یا بیلد Go/NDK سوالی داشت کامنت می‌گذارد.
   - پس از رفع موارد و **Merge** شدن MR، در چرخه بعدی بیلد F-Droid (معمولاً ۲ تا ۵ روز کاری) اپ با امضای F-Droid (یا Reproducible Build با امضای خودت اگر کلید را در metadata معرفی کنی) منتشر می‌شود.
6. **آپدیت‌های بعدی کاملاً خودکار می‌شوند:**
   با `AutoUpdateMode: Version` و `UpdateCheckMode: Tags`، هر وقت یک **Git Tag** جدید (مثلاً `v2.2.0`) بزنی، ربات F-Droid خودش نسخه جدید را شناسایی، بیلد و منتشر می‌کند.
   *(یادآوری: اگر می‌خواهی کلید امضای APK در F-Droid با کلید سایت/گیت‌هاب خودت یکی باشد، از همان ابتدا **Reproducible Builds** را در MR مشخص کن و `AllowedAPKSigningKeys` را بده.)*
