# مواصفات بروتوكول التكامل الكامل (الإصدار 2.0) — لتسليمها لمطور RestPro Desktop

جميع المسارات تعمل حصريًا عبر **HTTPS/TLS 1.2+** على الشبكة المحلية (المنفذ المقترح: `8443`) **دون اشتراط إنترنت خارجي**.
الإعلان التلقائي عبر mDNS: `_restpro-caller._tcp.`

## ملخص التغييرات الجديدة عن الإصدار 1.0 (مهم لمطور الكمبيوتر)

1. **إضافة endpoint جديد لاستقبال إشعارات التحويلات:** `POST /api/v1/transfers`.
2. **إضافة endpoint جديد لمزامنة إعدادات الوظائف:** `GET /api/v1/devices/config` (بالإضافة إلى إرجاع حقل `config` اختياريًا داخل `GET /api/v1/devices/me` و`GET /api/v1/pairing/status/{sessionId}`).
3. **إلغاء الاقتران أصبح من الكمبيوتر فقط:** لم يعد الهاتف يستدعي `POST /api/v1/devices/unpair`. بدلًا من ذلك يرسل الكمبيوتر `401 DEVICE_REVOKED` أو `status: "REVOKED"` أو `unpairCommand: true` من مسار `GET /api/v1/devices/me` أو `GET /api/v1/devices/config` أو عند محاولة الإرسال.
4. **مرونة استجابة ACK:** `ackId` و`recordedAt` أصبحا اختياريين على جانب الهاتف، بينما يُشترط تطابق `callId` / `transferId` وقيمة `status` (`"ACCEPTED"` أو `"DUPLICATE"`).

---

## 1. المصادقة وتعريف الجهاز

يرتبط كل عنصر محفوظ في طابور الهاتف بمعرّف `serverId` للكمبيوتر الذي كان مقترنًا وقت التقاطه، ولا يُرسل إلى خادم آخر بعد إعادة الاقتران. وتبقى السجلات القديمة التي لا تحمل `serverId` معزولة محليًا.

يجب أن تكون بصمة الشهادة المعلنة في `/api/v1/health` مطابقة تمامًا لبصمة شهادة TLS الفعلية، كما يجب أن تطابق بصمة استجابة `pairing/initiate` البصمة نفسها. يرفض الهاتف الاقتران عند الاختلاف.

- عند إتمام الاقتران، يصدر الكمبيوتر لكل هاتف **اعتمادًا فريدًا (`deviceToken`)** لا يُشارَك بين الأجهزة.
- يرسل الهاتف في كل طلب محمي الترويسة:
  ```http
  Authorization: Bearer <deviceToken>
  ```
- يتحقق الهاتف من هوية الكمبيوتر باستخدام بصمة شهادة TLS المثبتة (`SHA-256` hex) داخل Android Keystore.

---

## 2. فحص الخادم والاكتشاف
- **المسار:** `GET /api/v1/health`
- **المصادقة:** بدون رمز.
- **الاستجابة (`200 OK`):**
```json
{
  "status": "OK",
  "serverId": "restpro-srv-01",
  "serverName": "كاشير المطعم الرئيسي",
  "protocolVersion": "2.0",
  "certFingerprintSha256": "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99",
  "acceptsNewCalls": true
}
```

---

## 3. الاقتران الثنائي (كود 8 أرقام + رمز تحقق قصير)

### أ) `POST /api/v1/pairing/initiate`
الطلب:
```json
{
  "pairingCode": "48291735",
  "deviceId": "android-uuid",
  "deviceName": "هاتف الكاشير 1",
  "deviceModel": "Samsung SM-A556E",
  "appVersion": "2.0.0"
}
```
الاستجابة (`201 Created`):
```json
{
  "pairingSessionId": "pair-uuid",
  "verificationCode": "K4M-9P2",
  "expiresAt": "2026-12-23T20:35:00Z",
  "serverId": "restpro-srv-01",
  "serverName": "كاشير المطعم الرئيسي",
  "certFingerprintSha256": "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
}
```
الأخطاء: `400 INVALID_CODE` · `409 CODE_USED` · `410 CODE_EXPIRED`.

### ب) `POST /api/v1/pairing/confirm`
الطلب:
```json
{
  "pairingSessionId": "pair-uuid",
  "deviceId": "android-uuid",
  "verificationCode": "K4M-9P2",
  "approved": true
}
```

### ج) `GET /api/v1/pairing/status/{sessionId}`
عند موافقة الطرفين (`APPROVED`) يصدر `deviceToken` مرة واحدة فقط:
```json
{
  "pairingSessionId": "pair-uuid",
  "status": "APPROVED",
  "phoneConfirmed": true,
  "pcConfirmed": true,
  "deviceId": "android-uuid",
  "deviceToken": "<random-256bit-base64url>",
  "serverId": "restpro-srv-01",
  "serverName": "كاشير المطعم الرئيسي",
  "config": {
    "callsEnabled": true,
    "transfersEnabled": false,
    "extraTransferPackages": [],
    "configVersion": 1,
    "updatedAt": "2026-12-23T20:30:00Z"
  }
}
```

---

ملاحظة أمان: القيم الافتراضية للهاتف هي `callsEnabled=false` و`transfersEnabled=false`. يجب على الكمبيوتر إرسال إعداد صريح لتفعيل أي وظيفة بعد اكتمال الاقتران.

## 4. فحص الحالة ومزامنة إعدادات الوظائف وإلغاء الاقتران

### أ) `GET /api/v1/devices/me`
- **المصادقة:** `Authorization: Bearer <deviceToken>`
- **الاستجابة (`200 OK`):**
```json
{
  "deviceId": "android-uuid",
  "deviceName": "هاتف الكاشير 1",
  "serverId": "restpro-srv-01",
  "serverName": "كاشير المطعم الرئيسي",
  "status": "ACTIVE",
  "unpairCommand": false,
  "config": {
    "callsEnabled": true,
    "transfersEnabled": true,
    "extraTransferPackages": [],
    "configVersion": 2,
    "updatedAt": "2026-12-23T20:40:00Z"
  }
}
```

### ب) `GET /api/v1/devices/config` (مسار جديد مخصص للإعدادات)
- **المصادقة:** `Authorization: Bearer <deviceToken>`
- **الاستجابة (`200 OK`):**
```json
{
  "deviceId": "android-uuid",
  "status": "ACTIVE",
  "unpairCommand": false,
  "config": {
    "callsEnabled": true,
    "transfersEnabled": true,
    "extraTransferPackages": ["com.example.newwallet"],
    "configVersion": 3,
    "updatedAt": "2026-12-23T20:45:00Z"
  }
}
```

### أوضاع التشغيل الأربعة (مستقلة تمامًا):
| الوضع | `callsEnabled` | `transfersEnabled` |
| --- | :---: | :---: |
| استقبال المكالمات فقط | `true` | `false` |
| استقبال التحويلات فقط | `false` | `true` |
| المكالمات والتحويلات معًا | `true` | `true` |
| إيقاف الوظيفتين | `false` | `false` |

### إرسال أمر إلغاء الاقتران من الكمبيوتر:
يمكن للكمبيوتر إلغاء ربط الهاتف بإحدى طريقتين (أو كلتيهما):
1. إرجاع `401` مع `{ "error": "DEVICE_REVOKED", "message": "..." }` على أي طلب محمي.
2. إرجاع `200 OK` على `/api/v1/devices/me` أو `/api/v1/devices/config` مع `status: "REVOKED"` أو `unpairCommand: true`.

---

## 5. إرسال مكالمة واردة (Idempotent)
- **المسار:** `POST /api/v1/calls`
- **المصادقة:** `Authorization: Bearer <deviceToken>`
- **الطلب:**
```json
{
  "callId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "phoneNumber": "+201012345678",
  "receivedAt": "2026-12-23T20:30:00Z",
  "deviceId": "android-uuid",
  "attempt": 1
}
```
- **الاستجابة (`201 Created` أو `200 OK`):**
```json
{
  "callId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "status": "ACCEPTED",
  "ackId": "ack-12345",
  "recordedAt": "2026-12-23T20:30:01Z"
}
```
عند تكرار نفس `callId` يعيد الخادم `"status": "DUPLICATE"` ولا يكرر السجل.

---

## 6. إرسال إشعار تحويل مالي (جديد — Idempotent)
- **المسار:** `POST /api/v1/transfers`
- **المصادقة:** `Authorization: Bearer <deviceToken>`
- **ملاحظة:** الهاتف لا يحاول مطابقة التحويل مع أي أوردر؛ يرسل البيانات كما استُخرجت من الإشعار.
- **الطلب:**
```json
{
  "transferId": "trf-9f2c1b0a3e4d5f6a7b8c9d0e1f2a3b4c",
  "sourceApp": "VODAFONE_CASH",
  "packageName": "com.emeint.android.myservices",
  "amount": 1250.5,
  "currency": "EGP",
  "senderName": null,
  "senderPhone": "01012345678",
  "referenceNumber": "99887766",
  "occurredAt": "2026-12-23T20:32:10Z",
  "rawTitle": "فودافون كاش",
  "rawText": "تم استلام مبلغ ١٬٢٥٠٫٥٠ جنيه من رقم 01012345678 رقم العملية 99887766",
  "deviceId": "android-uuid",
  "attempt": 1
}
```
- **قيم `sourceApp`:** `"VODAFONE_CASH"` · `"INSTAPAY"` · `"OTHER"`.
- **الاستجابة (`201 Created` أو `200 OK`):**
```json
{
  "transferId": "trf-9f2c1b0a3e4d5f6a7b8c9d0e1f2a3b4c",
  "status": "ACCEPTED",
  "ackId": "ack-trf-1",
  "recordedAt": "2026-12-23T20:32:11Z"
}
```
عند تكرار نفس `transferId` يعيد الخادم `"status": "DUPLICATE"` ولا يكرر السجل.

---

## 7. جدول أكواد الأخطاء
| HTTP | `error` | المعنى | سلوك الهاتف |
| :---: | --- | --- | --- |
| `400` | `INVALID_CODE` | كود الاقتران خطأ | يعرض الرسالة |
| `409` | `CODE_USED` | كود مستخدم سابقًا | يعرض الرسالة |
| `410` | `CODE_EXPIRED` | كود منتهي الصلاحية | يعرض الرسالة |
| `401` | `UNAUTHORIZED` | جهاز غير مقترن | يحتفظ بالطابور ويعرض خطأ |
| `401` | `DEVICE_REVOKED` | إلغاء ربط معتمد من الكمبيوتر | يمسح اعتماد الجهاز محليًا |
| `503` | `SERVER_OFFLINE` | الكمبيوتر متوقف مؤقتًا | يحتفظ بالبيانات ويعيد المحاولة |
