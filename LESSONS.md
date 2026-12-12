# LESSONS — سجل الدروس
<!-- managed by mistake-memory skill -->

## Active Rules
<!-- أهم 10 قواعد كحد أقصى، سطر واحد لكل قاعدة، تُقرأ في بداية كل مهمة -->
- [L-001] استمدّ المسار النشط للوكيل الصوتي من `BackendRepository` (الـ Primary backend) قبل أي fallback إلى `OpenClaw` أو `wakewordConnectionType`.
- [L-002] في وضع `Auto` للتعرف على الكلام، لا تفرض `ar-SA` أو `Locale.getDefault()` على `EXTRA_LANGUAGE`؛ فعّل `EXTRA_ENABLE_LANGUAGE_DETECTION` (API 33+) واكتشف لغة النص الناتج لتمريرها إلى `TTSManager`.
- [L-003] تأكد دائماً من ظهور زر `Loop` بأيقونة واضحة وتخطيط لا يقص العناصر على الشاشات الضيقة بجانب محدد اللغة في `VoiceSurface.kt`.

## Log

### L-001 | 2026-12-12 | routing | verified | الاستخدام: 1 | آخر استخدام: 2026-12-12
**الخطأ:** توجيه `VoiceModeOverlay` / `OpenClawSession` إلى `OpenClaw` بشكل افتراضي وظهور خطأ `"OpenClaw is not connected"` رغم ضبط `Hermes Agent` كـ Primary backend.
**السبب الجذري:** دالة `effectiveVoiceTarget()` في `OpenClawSession.kt` اعتمدت على `wakewordConnectionType` (الذي يميل إلى `gateway`) وتجاهلت الـ Primary backend المضبوط في `BackendRepository`، كما أن `onShow()` فحص `nodeRuntime.chatHealthOk` و`settings.isConfigured()` المرتبطين بـ OpenClaw.
**القاعدة:** استمدّ المسار النشط للوكيل الصوتي من `BackendRepository` (الـ Primary backend) قبل أي fallback إلى `OpenClaw` أو `wakewordConnectionType`، ولا تفحص صحة OpenClaw Gateway عند استهداف `Hermes Agent`.
**متى تنطبق:** أي مسار اتصال صوتي أو Overlay يفتح من النظام أو من شاشة المحادثة.

### L-002 | 2026-12-12 | speech | verified | الاستخدام: 1 | آخر استخدام: 2026-12-12
**الخطأ:** عند اختيار `Auto` ونطق جملة إنجليزية مثل `"How are you"`، يفسرها المحرك بحروف عربية (`"هو ار يو"`).
**السبب الجذري:** اشتراط `LANGUAGE_DETECTION_API = 34` بدلاً من `33`، وعدم ضبط `EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE = false`، والرجوع إلى `Locale.getDefault()` (`ar-SA`) على الأجهزة الأقل أو عند غياب كشف اللغة، وعدم تمرير اللغة المكتشفة من النص الناتج إلى `TTSManager` في `OpenClawSession`.
**القاعدة:** في وضع `Auto`، فعّل `EXTRA_ENABLE_LANGUAGE_DETECTION` و`EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES` و`EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE = false` على API 33+ دون فرض `ar-SA` على `EXTRA_LANGUAGE`، واكتشف لغة النص الناتج عبر `VoiceLanguage` لتمريرها إلى `TTSManager`.
**متى تنطبق:** أي تعديل على `SpeechRecognizerManager.kt` أو `VoiceLanguage.kt` أو تهيئة STT/TTS.

### L-003 | 2026-12-12 | ui | verified | الاستخدام: 1 | آخر استخدام: 2026-12-12
**الخطأ:** اختفاء أو ضعف بروز زر `Loop` في الشريط العلوي لبطاقة `VoiceSurface.kt`.
**السبب الجذري:** وضع عناصر الشريط العلوي في مساحة ضيقة بدون تمييز لوني كافٍ أو أيقونة واضحة لحالة التفعيل والإيقاف.
**القاعدة:** اعرض زر `Loop` بأيقونة تكرار وحالة لونية واضحة (زمردي عند التفعيل ورمادي عند الإيقاف) بجانب كبسولة اللغة داخل شريط علوي منظم لا يقص العناصر على الشاشات الصغيرة.
**متى تنطبق:** أي تصميم أو تعديل على الشريط العلوي لبطاقة `VoiceSurface.kt`.
