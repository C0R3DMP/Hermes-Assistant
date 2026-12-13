# TECHLEAD — سجل القيادة الفنية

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

## قواعد العمل في هذه الجلسة
1. اقرأ `LESSONS.md` قبل أي تعديل.
2. Investigate before edit: لا تفترض وجود قدرة في الـ Bridge.
3. Test-first، والاختبارات على JVM فقط (لا Android SDK محلي).
4. لا تعلن الاكتمال قبل نجاح CI وربط رابط التشغيل.
