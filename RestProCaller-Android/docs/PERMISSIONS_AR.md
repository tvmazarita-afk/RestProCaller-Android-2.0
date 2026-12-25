# قائمة الصلاحيات في تطبيق RestPro Caller (الإصدار 2.0)

| الصلاحية / الدور | النوع | السبب |
| --- | --- | --- |
| `INTERNET` | عادية | إرسال المكالمات والتحويلات إلى كمبيوتر RestPro داخل الشبكة المحلية عبر HTTPS فقط. |
| `ACCESS_NETWORK_STATE` | عادية | رصد حالة الشبكة المحلية لإعادة تفريغ الطوابير فور عودة الاتصال. |
| `ACCESS_WIFI_STATE` | عادية | دعم التحقق من اتصال Wi-Fi المحلي. |
| `CHANGE_WIFI_MULTICAST_STATE` | عادية | اكتشاف كمبيوتر RestPro تلقائيًا عبر mDNS/NSD. |
| `RECEIVE_BOOT_COMPLETED` | عادية | استعادة جدولة إرسال المكالمات والتحويلات المعلقة بعد إعادة تشغيل الهاتف. |
| `POST_NOTIFICATIONS` | اختيارية (Android 13+) | تنبيه عند تراكم بيانات تعذر تسليمها أو وجود صلاحية ناقصة. |
| `ROLE_CALL_SCREENING` | دور نظام بموافقة المستخدم | تفعيل `CallScreeningService` لقراءة رقم المتصل الوارد فقط دون جعل التطبيق تطبيق الهاتف الافتراضي. |
| `BIND_SCREENING_SERVICE` | حماية خدمة | يُعلن على خدمة المكالمات لضمان أن نظام Android وحده يستدعيها. |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | حماية خدمة + موافقة يدوية | تفعيل `NotificationListenerService` لقراءة إشعارات التحويلات (Vodafone Cash وInstaPay) فقط بعد موافقة المستخدم من إعدادات Android. |

## صلاحيات لا يطلبها التطبيق عمدًا
- `ROLE_DIALER` / `InCallService`
- `READ_CONTACTS`
- `READ_CALL_LOG`
- `ANSWER_PHONE_CALLS`
- `CALL_PHONE`
- `READ_SMS`

## توضيح أمني صريح
التطبيق العادي على Android **لا يمكنه منع المستخدم من إلغاء تثبيت التطبيق أو سحب الصلاحيات يدويًا** من إعدادات النظام؛ فرض هذا النوع من القيود يتطلب إدارة أجهزة مؤسسية (MDM / Device Owner).
