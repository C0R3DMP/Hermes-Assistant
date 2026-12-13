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

## قواعد العمل في هذه الجلسة
1. اقرأ `LESSONS.md` قبل أي تعديل.
2. Investigate before edit: لا تفترض وجود قدرة في الـ Bridge.
3. Test-first، والاختبارات على JVM فقط (لا Android SDK محلي).
4. لا تعلن الاكتمال قبل نجاح CI وربط رابط التشغيل.
