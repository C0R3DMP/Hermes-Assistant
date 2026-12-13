# TECHLEAD — سجل القيادة الفنية

## Parked
- **أولوية Vosk (محرك STT محلي):** مؤجلة. المسار الحالي يعتمد على `SpeechRecognizerManager` في النظام، وأوامر الجهاز تُنفّذ محلياً عبر `LocalVoiceIntentRouter` بلا شبكة. لا حاجة لـ Vosk قبل تجربة Milestone 2/3 على جهاز حقيقي.

## Milestones

### Milestone 1 — Voice routing + session hardening — مغلق
- **الالتزام المستقر:** `48f73b9` (`fix(setup): resolve live model for first-run probe`).
- **النطاق المنجز:** توجيه الصوت حسب `BackendRepository` (L-001)، كشف لغة STT التلقائي (L-002)، حماية `VoiceSessionGuard` (L-004)، إخفاء نصوص الكلام من السجلات (L-006)، تمرير `BridgeContextSummary` في جلسات Hermes الصوتية (L-009).

### Milestone 2 — Local Fast-Path Intents — مفتوح (البند المتبقي: تجربة على جهاز)
- **الهدف:** تنفيذ أوامر صوتية مباشرة على الجهاز عبر `BridgeRegistry` قبل أي اتصال بـ LLM، مع fallback كامل عند عدم التطابق أو الفشل.
- **المكوّنات:**
  - `ui/voice/LocalVoiceIntentRouter.kt` — موجّه نقي (Pure Kotlin) بلا أنواع Android.
  - `ui/voice/LocalVoiceIntentDispatcher.kt` — ينفّذ الأمر، يحفظ الدورين في `ChatRepository`، ويسلّم الرد.
  - `ChatViewModel.sendMessage` → `buildLocalVoiceFastPath` قبل `sendToBackend` (الوضع الصوتي داخل التطبيق).
  - `OpenClawSession.sendToOpenClaw` → `buildLocalVoiceFastPath` قبل `sendToVoiceBackend` (جلسة الصوت من النظام)، مع `VoiceSessionGuard` و`ContinuousVoicePolicy` و`AndroidTTSProvider` كما هي.
- **اللغات:** `ar`, `en`, `tr`.
- **حراسة التطابق الخاطئ:** مطابقة كاملة للجملة (لا كلمات مفتاحية) + استثناء أسئلة الشرح (`كيف`, `لماذا`, `how do`, `why`, `nasıl`, `neden`).
- **بوابة الأدلة:** `android-ci.yml` على `main` (`:app:testStandardDebugUnitTest` + `:app:assembleStandardDebug`).
- **الحالة:** CI ناجح على `0fa670c` (run 49085215642). تحقّق ترجمة واختبارات JVM؛ لا تجربة جهاز بعد.

### Milestone 3 — تحسين UI/UX (شاشة المحادثة + Voice Mode) — مفتوح
- **الهدف:** وضوح حالات Voice Mode، شريط تحكم مريح للإبهام، تمييز الرد المحلي، شرائح أوامر سريعة، وصقل شريط الحالة والتباعد — دون كسر لوحة Obsidian AI أو منطق الجلسة.
- **المنطق النقي + اختباراته:**
  - `ui/voice/VoiceUiStatus.kt` — يحوّل `VoicePhase` + علم التنفيذ المحلي إلى `VoiceUiStatus` (بما فيه `LOCAL`).
  - `ui/voice/QuickAction.kt` — كتالوج الشرائح؛ لا تظهر شريحة إلا إذا كانت قدرتها موجودة في `BridgeRegistry`، وكل جملة تطابق `LocalVoiceIntentRouter` (اختبار يحرس ذلك).
  - `ui/chat/MessageOrigin.kt` — مصدر الرسالة (`USER` / `LOCAL` / `LLM`) وسجل الردود المحلية الأخيرة (محصور في 20)، ومؤشر الاتصال (`CONNECTED` / `LOCAL_ONLY`).
- **الواجهة:** `state_local_executing` + `voice_hint_local`، شارة ⚡ Local على فقاعة الرد المحلي، صف شرائح فوق شريط الإدخال (يظهر عندما يكون الحقل فارغًا)، مؤشر «Online / Local mode» في الـ TopBar، أهداف لمس 48dp للغة وLoop، و`WindowInsets.safeDrawing` في الـ Overlay.
- **حراسة:** لا تغيير في `VoiceSessionGuard` أو `ContinuousVoicePolicy` أو `alreadyPersisted`، ولا طباعة نصوص كلام في Logcat.
- **الحالة:** CI ناجح على `94ef7ca` (run 49089805830): `Run unit tests` + `Build debug APK` + `Upload the APK`. لا تجربة جهاز بعد.

### Milestone 3.1 — إصلاح Voice Mode + Chat + توحيد Home — منفَّذ (بانتظار جهاز)
- **التحقيق:** مسار الكلام مربوط بالـ dispatcher في الموضعين (`ChatViewModel.sendMessage` و`OpenClawSession.sendToOpenClaw`)، لكن `LocalVoiceIntentRouter.route` يعيد `null` عندما تكون `availableCapabilities` فارغة أو بلا القدرة، وهذه المجموعة تُفلتر بـ `MobileBridgeConfig.allowedCapabilityGroups` (إعداد Bridge للوكلاء الخارجيين). إيقاف مجموعة `device` أو فشل تحميل `EncryptedSharedPreferences` يفرغ المجموعة فيهبط «كم مستوى الصوت» إلى LLM بصمت.
- **الإصلاح الجذري:**
  - `ui/voice/LocalVoiceAvailability.kt` — يضيف قراءات آمنة بلا صلاحيات (`audio.volume.get`, `brightness.get`) فوق قدرات Bridge، ويُستدعى في `ChatViewModel` و`OpenClawSession`.
  - `ChatViewModel.sendVoiceUtterance` — كل نتيجة كلام نهائية تمر من الـ dispatcher قبل الشبكة، ولا تعتمد على علم قابل لإعادة الضبط.
  - `LocalVoiceIntentRouter` — تطبيع المسافات الصوتية: إزالة التشكيل والتطويل، وتحويل `كام` → `كم` و`مستوي` → `مستوى` دون مطابقة داخل كلمة.
  - `ui/voice/SpokenTextPreview.kt` — تنظيف Markdown قبل عرض الرد في بطاقة Voice Mode.
- **الواجهة:** `navigationBarsPadding` + `imePadding` على شريط أزرار Voice Mode، بطاقة نص بـ `weight(1f)` على الشاشة الكاملة، `Ltr` ثابت لشريط اللغات والحالات والأزرار، شريط إدخال بسطر واحد للـ placeholder وزر ميكروفون 48dp، عنوان محادثة 17sp بسطر واحد، شرائح 34dp، ولوحة Obsidian في `Theme.kt`/`Color.kt` + `MainActivity` + `PrimaryBackendCard` (بدل `#FF5722`).
- **الحراسة:** لا تغيير في `VoiceSessionGuard` / `ContinuousVoicePolicy` / `alreadyPersisted`، ولا طباعة نصوص كلام.
- **بوابة الأدلة:** 36 اختبار JVM محلي (بما فيها اختبار يثبت أن «كم مستوى الصوت» لا يلمس الشبكة مع مجموعات Bridge فارغة) + `android-ci.yml` على `main`.

### Milestone 3.2 — إصلاح دورة حياة الميكروفون + إعادة تصميم Voice Mode — منفَّذ (بانتظار جهاز)
- **السبب الجذري للمؤشر الأخضر:** `SpeechRecognizerManager` كان يطلق `cancel/destroy` داخل `GlobalScope` (تنفيذ مؤجل وغير مرتب)، ويصفّر حقل `recognizer` فوراً، فيبقى كائن قديم يملك جلسة التقاط. كما أن `ChatActivity.onDestroy` لم يكن يغلق جلسة Voice Mode (و`onPause` يتخطى الإيقاف عندما تكون الجلسة نشطة)، و`OpenClawSession.onDestroy` لم يكن يوقف `listeningJob` ولا يدمر الـ recognizer.
- **الإصلاح:**
  - `speech/MicrophoneCapture.kt` — مالك نقي واحد لكل التقاط: handle، رفض `canEmit` بعد الإغلاق، وإغلاق مرة واحدة فقط.
  - `SpeechRecognizerManager` — `stopListening()` حقيقي: إغلاق الحارس أولاً ثم `setRecognitionListener(null)` + `cancel()` + `destroy()` على الـ main، بلا `GlobalScope`، ولا يحذف إلا الـ recognizer الذي يملكه الـ handle.
  - `VoiceSessionGuard` — حالة صريحة (IDLE/STARTING/LISTENING/PROCESSING/STOPPING/CLOSED) و`requestStop()` مرة واحدة، و`canSpeak` ترفض أثناء STOPPING.
  - `ChatViewModel` — `releaseVoiceCapture()` واحدة، `onHostDestroyed()`، و`requireOpenSession` يمنع أي إعادة تشغيل متأخرة.
  - `ChatActivity.onDestroy` → `onHostDestroyed()`، و`OpenClawSession.onDestroy` يغلق الجلسة ويحرر الموارد.
- **الواجهة:** Bottom Sheet منزلق (scrim + حواف علوية 30dp)، كرة صوتية واحدة بهالة ناعمة (تنفّس/استماع بمستوى RMS الحقيقي/معالجة/تحدث/خطأ)، نص مختصر، وأزرار عائمة 48–72dp بلا حدود متداخلة.
- **RTL:** `VoiceTextDirectionResolver` يحدد اتجاه كل عنصر نص من نصّه فقط؛ الإنجليزية والتركية LTR والعربية RTL، والقوائم/الأيقونات تبقى LTR.
- **التحقق:** اختبارات JVM جديدة (`MicrophoneCaptureTest`, `VoiceTextDirectionTest`, `VoiceLifecycleReleaseTest`, إضافات `VoiceSessionGuardTest`) + `android-ci.yml`. لم تُجرَّب على جهاز.

## قواعد العمل في هذه الجلسة
1. اقرأ `LESSONS.md` قبل أي تعديل.
2. Investigate before edit: لا تفترض وجود قدرة في الـ Bridge.
3. Test-first، والاختبارات على JVM فقط (لا Android SDK محلي).
4. لا تعلن الاكتمال قبل نجاح CI وربط رابط التشغيل.
