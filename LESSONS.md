# LESSONS — سجل الدروس
<!-- managed by mistake-memory skill -->

## Active Rules
<!-- أهم 10 قواعد كحد أقصى، سطر واحد لكل قاعدة، تُقرأ في بداية كل مهمة -->
- [L-001] استمدّ المسار النشط للوكيل الصوتي من `BackendRepository` (الـ Primary backend) قبل أي fallback إلى `OpenClaw` أو `wakewordConnectionType`.
- [L-002] في وضع `Auto` للتعرف على الكلام، لا تفرض `ar-SA` أو `Locale.getDefault()` على `EXTRA_LANGUAGE`؛ فعّل `EXTRA_ENABLE_LANGUAGE_DETECTION` (API 33+) واكتشف لغة النص الناتج لتمريرها إلى `TTSManager`.
- [L-003] تأكد دائماً من ظهور زر `Loop` بأيقونة واضحة وتخطيط لا يقص العناصر على الشاشات الضيقة بجانب محدد اللغة في `VoiceSurface.kt`.
- [L-004] احمِ كل جلسة صوتية في `OpenClawSession` و`ChatViewModel` عبر `VoiceSessionGuard`، وألغِ مهام المهلة (مثل `2000ms`) عند الإغلاق أو التبديل، واحفظ رسالة المستخدم في `chatRepository` قبل طلب الشبكة.
- [L-005] لا تُلغِ كتم الميكروفون قسراً عند تغيير اللغة (`setVoiceLanguage`)، وصفّر `detectedInputLanguage` مع بداية كل جولة استماع، وشغّل نغمة الاستماع قبل فتح الميكروفون.
- [L-006] لا تطبع نصوص كلام المستخدم (`SpeechResult`) أو روابط الإعداد الكاملة (`url` مع query params) في Logcat خارج `BuildConfig.DEBUG`.
- [L-007] خزّن تدرجات وألوان `AnimatedAiOrb` عبر `remember` خارج دالة الرسم، واضبط اتجاه `RTL/LTR` لكل فقاعة محادثة في `ChatActivity` مثل `VoiceSurface`.

- [L-008] احصر معماريات NDK في debug على `arm64-v8a` و`armeabi-v7a` افتراضياً (مع `-PBUILD_ALL_ABIS=true` عند الحاجة للمحاكيات) وفعّل `isShrinkResources = true` مع قواعد Kotlinx Serialization في `release`.
- [L-009] أعلم `Hermes Agent` في الوضع الصوتي بقدرات `Mobile Bridge` المفعّلة وبوابات الموافقة عبر `BridgeContextSummary`، ولا تسمح لاختبار الصوت المحلي (`Offline Voice Test`) بإجراء أي اتصال شبكة.
- [L-010] نفّذ أوامر الجهاز الصوتية محلياً عبر `LocalVoiceIntentRouter` + `BridgeRegistry` قبل أي طلب LLM، واقبل فقط مطابقة كاملة للجملة مع قدرة موجودة فعلاً، وأعد أي سؤال شرح أو فشل تنفيذ إلى مسار LLM.
- [L-011] أظهر للرد المحلي حالة مستقلة (`VoiceUiStatus.LOCAL`) وشارة على الفقاعة، واستخرج كل منطق الحالة إلى Kotlin نقي مختبَر، واعرض شرائح سريعة فقط لقدرات موجودة فعلاً في `BridgeRegistry`.
- [L-013] امتلك الميكروفون في مالك واحد لكل مكون: `SpeechRecognizerManager` يُغلِق عبر `MicrophoneCapture` (handle لكل التقاط، `cancel()` ثم `destroy()` على الـ main، إغلاق مرة واحدة فقط)، و`VoiceSessionGuard` حالة صريحة (`requestStop` مرة واحدة)، ولا تسمح لأي `delay`/callback متأخر بإعادة تشغيل جلسة مغلقة (`requireOpenSession`).
- [L-012] لا تربط قدرات القراءة الآمنة (`audio.volume.get`, `brightness.get`) بمجموعات `MobileBridgeConfig`: مرّر كل نتيجة كلام عبر `sendVoiceUtterance` → `LocalVoiceIntentDispatcher`، وأضف `LocalVoiceAvailability` حتى لا تصل الأوامر المحلية إلى LLM عند إيقاف مجموعات الـ Bridge، ووحّد أشكال النطق الشائعة (`كام`, `مستوي`) في `LocalVoiceIntentRouter`.

## Log

### L-013 | 2026-12-13 | voice | unverified | الاستخدام: 1 | آخر استخدام: 2026-12-13
**الخطأ:** مؤشر الميكروفون الأخضر يبقى ظاهراً بعد X أو إغلاق Voice Mode أو تدمير الشاشة، رغم أن الصوت يتوقف ظاهرياً.
**السبب الجذري:** `SpeechRecognizerManager` أطلق `cancel/destroy` داخل `GlobalScope` (تنفيذ مؤجل) مع تصفير حقل `recognizer` فوراً، فبقي كائن قديم يملك جلسة الالتقاط، و`awaitClose` كان يصفّر الحقل فوق recognizer أحدث. كذلك `ChatActivity.onDestroy` لم يكن يغلق الجلسة (`onPause` يتخطى الإيقاف عندما تكون الجلسة نشطة)، و`OpenClawSession.onDestroy` لم يكن يوقف `listeningJob`.
**القاعدة:** لكل مكوّن مالك واحد للميكروفون: أغلق الحارس أولاً (`MicrophoneCapture.handle`) ثم `setRecognitionListener(null)` + `cancel()` + `destroy()` على الـ main، مرة واحدة فقط، وبلا `GlobalScope`. أضف `requestStop()` مرة واحدة في `VoiceSessionGuard`، و`requireOpenSession` لأي إعادة تشغيل مؤجلة، واغلق الجلسة في `onDestroy` каждой شاشة.
**متى تنطبق:** أي تعديل على `SpeechRecognizerManager.kt` أو `MicrophoneCapture.kt` أو `VoiceSessionGuard.kt` أو `ChatViewModel.setVoiceModeActive` أو `onDestroy` في `ChatActivity` / `OpenClawSession`.
**التحقق:** `:app:compileStandardDebugKotlin` واختبارات JVM محلية؛ لم يُفحص المؤشر على جهاز.

### L-012 | 2026-12-13 | voice | verified | الاستخدام: 1 | آخر استخدام: 2026-12-13
**الخطأ:** عبارة «كم مستوى الصوت» في Voice Mode وصلت إلى LLM (`skynode`) بدل التنفيذ المحلي.
**السبب الجذري:** `LocalVoiceIntentRouter.route` يرفض كل الجمل عندما تكون `availableCapabilities` فارغة أو لا تحتوي القدرة، وهذه المجموعة تأتي من `MobileBridgeConfig.allowedCapabilityGroups` (إعداد خاص بـ Bridge للوكلاء الخارجيين). إيقاف مجموعة `device` أو فشل تحميل `EncryptedSharedPreferences` يجعل مجموعة القدرات فارغة، فيهبط الأمر إلى LLM بصمت. كما كان المسار معلّقاً على علم `lastInputWasVoice` وحده، وكانت أشكال النطق (`كام`, `مستوي`) لا تطابق.
**القاعدة:** `LocalVoiceAvailability.resolve(bridgeVisible)` تضيف قراءات آمنة بلا صلاحيات، واستدعها في `ChatViewModel` و`OpenClawSession`. مرّر نتائج الكلام عبر `sendVoiceUtterance`. طبّع أشكال النطق العربية في `normalize` دون مطابقة داخل كلمة.
**متى تنطبق:** أي تعديل على `LocalVoiceIntentRouter.kt` أو `LocalVoiceIntentDispatcher.kt` أو ربط Voice Mode بـ ChatViewModel.
**التحقق:** اختبارات JVM محلية 36/36 (بما فيها «كم مستوى الصوت» مع مجموعات Bridge فارغة) + CI.

### L-011 | 2026-12-13 | ui | verified | الاستخدام: 1 | آخر استخدام: 2026-12-13
**الخطأ:** لم يكن المستخدم يعرف إن كان الرد صادراً عن الجهاز أم عن الخادم، ولا توجد حالة بصرية لتنفيذ محلي، وكانت أزرار اللغة وLoop أصغر من هدف لمس مريح.
**السبب الجذري:** `VoicePhase` يغطي IDLE/LISTENING/THINKING/SPEAKING/ERROR فقط، والشرائط السريعة غير موجودة، والمحادثة لم تكن تُميّز مصدر الرسالة.
**القاعدة:** ضع منطق العرض الجديد في ملفات نقية قابلة للاختبار (`VoiceUiStatus`, `QuickActionCatalog`, `MessageOriginResolver`)، واربط الشرائح بقدرات `BridgeRegistry` فقط، وأبقِ أهداف اللمس ≥ 48dp و`WindowInsets` في Voice Mode.
**متى تنطبق:** أي تعديل على `VoiceSurface.kt` أو `VoiceModeOverlay.kt` أو `ChatActivity.kt` أو إضافة حالة عرض جديدة.
**التحقق:** CI ناجح على `main` (run 49089805830، commit `94ef7ca`)؛ الاختبارات الجديدة مرّت 35/35 محلياً. لم تُفحص الواجهة على هاتف.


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

### L-004 | 2026-12-12 | sessions | unverified | الاستخدام: 0 | آخر استخدام: -
**الخطأ:** غياب `VoiceSessionGuard` في `OpenClawSession`، وعدم إلغاء مهمة مهلة `2000ms` في `startListening()`، وعدم حفظ رسالة المستخدم في `chatRepository` عند الإرسال عبر Hermes، وتهيئة `continuousVoiceLoop` بقيمة ثابتة `true`.
**السبب الجذري:** الاعتماد على `isUserDismissed` فقط في الـ Overlay وترك كتلة حفظ الرسالة في `sendToOpenClaw()` بعد شرط إرجاع مبكر، مع تجاهل قراءة `settings.continuousVoiceLoop` عند التهيئة.
**القاعدة:** احمِ كل جلسة صوتية عبر `VoiceSessionGuard`، واحفظ مراجع مهام المهلة لإلغائها عند الإغلاق، واحفظ سؤال المستخدم في `chatRepository` قبل إرسال الطلب، وزامن `continuousVoiceLoop` مع `SettingsRepository` عند التهيئة.
**متى تنطبق:** أي تعديل على دورة حياة الجلسة الصوتية في `OpenClawSession` أو `ChatViewModel`.

### L-005 | 2026-12-12 | speech | unverified | الاستخدام: 0 | آخر استخدام: -
**الخطأ:** إلغاء كتم الميكروفون قسراً عند استدعاء `setVoiceLanguage()`، وتسرب `detectedInputLanguage` بين الجولات، واستخدام `collectLatest` مع تأخيرات داخلية، وتداخل نغمة `VoiceCue.LISTENING` مع الميكروفون المفتوح، وعدم معالجة `ERROR_LANGUAGE_NOT_SUPPORTED (12)` / `ERROR_LANGUAGE_UNAVAILABLE (13)` في `OpenClawSession`.
**السبب الجذري:** إعادة تشغيل الاستماع دون فحص `isVoiceMicMuted`، وعدم تصفير `detectedInputLanguage` مع بداية كل جولة، وتشغيل النغمة في `SpeechResult.Ready`.
**القاعدة:** تحقّق من `!isVoiceMicMuted` قبل إعادة تشغيل الميكروفون في `setVoiceLanguage()`، وصفّر `detectedInputLanguage = null` في بداية `startListening()`، وشغّل نغمة الاستماع قبل فتح الميكروفون، واستخدم `collect` مع معالجة أخطاء اللغة غير المدعومة.
**متى تنطبق:** أي تعديل على تدفق `startListening` أو تبديل اللغة أو معالجة أخطاء STT.

### L-006 | 2026-12-12 | security | unverified | الاستخدام: 0 | آخر استخدام: -
**الخطأ:** طباعة `SpeechResult` الكامل بمستوى `Log.e` في `ChatViewModel` وطباعة `url` الكامل في `GatewayConfigUtils` حتى في نسخ الإصدار.
**السبب الجذري:** ترك سجلات تشخيصية تحتوي على مدخلات المستخدم الصوتية أو معاملات الاستعلام دون حصرها في `BuildConfig.DEBUG` أو تنقيحها.
**القاعدة:** امنع طباعة نصوص كلام المستخدم الخام في السجلات، واحصر سجلات التشخيص التفصيلية في `BuildConfig.DEBUG` مع حذف query parameters من أي `url` مسجل.
**متى تنطبق:** أي إضافة أو مراجعة لعبارات `Log.*` في مسارات الصوت أو إعدادات الشبكة.

### L-007 | 2026-12-12 | ui | unverified | الاستخدام: 0 | آخر استخدام: -
**الخطأ:** تخصيص كائنات `Brush` كل إطار في `AnimatedAiOrb`، وتوسيط `Row` قابل للتمرير في `VoiceSurface`، وبقاء ألوان قديمة في `VoiceModeOverlay` و`ChatActivity`، وعدم ضبط `RTL/LTR` لفقاعات الدردشة في `ChatActivity`.
**السبب الجذري:** إنشاء قوائم الألوان و`Brush.sweepGradient` داخل `Canvas`، وعدم توحيد جميع مؤشرات `ChatActivity` مع لوحة `VoiceSkin`.
**القاعدة:** خزّن تدرجات وقوائم ألوان `AnimatedAiOrb` عبر `remember`، واستخدم لوحة Obsidian AI (`0xFF0B0E14` / `0xFF131824` / `0xFF161C2B`) في كل الشاشات الصوتية والدردشة، واضبط `LocalLayoutDirection` لكل فقاعة رسالة حسب لغتها.
**متى تنطبق:** أي تعديل على واجهات Compose في `VoiceSurface.kt` أو `VoiceModeOverlay.kt` أو `ChatActivity.kt`.

### L-008 | 2026-12-12 | build | unverified | الاستخدام: 0 | آخر استخدام: -
**الخطأ:** تضخم حجم ملف `standardDebug` APK إلى ~90.6 MB بسبب تضمين مكتبات C++ الأصلية لمعماريات المحاكيات (`x86` و`x86_64`) في الحزمة الافتراضية.
**السبب الجذري:** عدم تقييد `abiFilters` في `app/build.gradle.kts` وعدم تفعيل `isShrinkResources = true` في `release`.
**القاعدة:** احصر `abiFilters` في `debug` على `arm64-v8a` و`armeabi-v7a` ما لم يُمرر `-PBUILD_ALL_ABIS=true`، وفعّل `isMinifyEnabled = true` و`isShrinkResources = true` في `release` مع قواعد ProGuard لـ Vosk وKotlinx Serialization وOkHttp وCompose.
**متى تنطبق:** أي تعديل على `app/build.gradle.kts` أو `app/proguard-rules.pro`.

### L-010 | 2026-12-13 | voice | verified | الاستخدام: 1 | آخر استخدام: 2026-12-13
**الخطأ:** كل أمر صوتي قصير (مثل «كم مستوى الصوت») كان يذهب إلى الـ LLM، فيتعطل عند غياب الاتصال أو رصيد المزوّد رغم أن الجهاز يستطيع تنفيذه فوراً.
**السبب الجذري:** عدم وجود طبقة توجيه محلية قبل `sendToBackend`، والاعتماد الكامل على `PrimaryBackendDispatcher` لكل نص نهائي من STT.
**القاعدة:** أضف موجّهاً نقياً (`LocalVoiceIntentRouter`) يطابق الجملة كاملة قبل الشبكة، واربطه بقدرات `BridgeRegistry` المتاحة فقط، واحفظ الدورين في `ChatRepository` وسلّم الرد عبر `afterResponseReceived` (لاحترام `VoiceSessionGuard` و`ContinuousVoicePolicy`)، وأعد الأسئلة العامة والفشل إلى مسار LLM.
**متى تنطبق:** أي تعديل على مسار `SpeechResult.Result` أو `sendMessage` في `ChatViewModel` أو `sendToOpenClaw` في `OpenClawSession` أو إضافة قدرة جديدة في الـ Bridge.
**التحقق:** `Android CI` على `main` ناجح (`:app:testStandardDebugUnitTest` + `:app:assembleStandardDebug`)، والمسار مربوط الآن في `ChatViewModel.sendMessage` و`OpenClawSession.sendToOpenClaw`؛ لم يُجرّب على جهاز.

### L-009 | 2026-12-12 | bridge | unverified | الاستخدام: 0 | آخر استخدام: -
**الخطأ:** عدم وعي `Hermes Agent` في الوضع الصوتي بقدرات `Mobile Bridge` المتاحة على الهاتف، وغياب أداة فحص صوتي محلي معزول عن الشبكة.
**السبب الجذري:** إرسال رسالة المستخدم الصوتية فقط عبر `PrimaryBackendDispatcher` دون حقن ملخص `BridgeRegistry`، والاعتماد على اتصال الخادم لاختبار الميكروفون والنطق.
**القاعدة:** مرّر ملخص `BridgeContextSummary` في `systemContext` لجلسات Hermes الصوتية عندما يكون `Mobile Bridge` مفعّلاً، واعزل اختبار الصوت المحلي في `SelfCheckActivity` عبر `VoiceSessionGuard` و`AndroidTTSProvider` بدون أي طلب شبكة.
**متى تنطبق:** أي تطوير على مسار `Hermes` الصوتي أو شاشة التشخيص `SelfCheckActivity`.
