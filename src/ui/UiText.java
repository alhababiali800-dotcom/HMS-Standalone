package ui;

import java.awt.ComponentOrientation;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.DateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class UiText {
    private static final Map<String, String> ARABIC = arabicText();
    private static boolean arabic = Locale.getDefault().getLanguage().equals("ar");
    private static Path settings;

    private UiText() { }

    static boolean arabic() { return arabic; }
    static Locale locale() { return arabic ? Locale.forLanguageTag("ar") : Locale.ENGLISH; }
    static ComponentOrientation orientation() { return ComponentOrientation.getOrientation(locale()); }
    static String switchLabel() { return arabic ? "English" : "العربية"; }

    static void configure(Path dataDirectory) {
        settings = dataDirectory.resolve(".hms-language");
        if (!Files.isRegularFile(settings)) return;
        try { arabic = Files.readString(settings).trim().equals("ar"); }
        catch (IOException ignored) { }
    }

    static void toggle() {
        arabic = !arabic;
        if (settings == null) return;
        try { Files.writeString(settings, arabic ? "ar" : "en"); }
        catch (IOException ignored) { }
    }

    static String t(String key) { return arabic ? ARABIC.getOrDefault(key, key) : key; }
    static String format(String key, Object... args) { return String.format(Locale.ROOT, t(key), args); }
    static String today() { return DateFormat.getDateInstance(DateFormat.LONG, locale()).format(new Date()); }

    static String error(String message) {
        if (message == null || message.isBlank()) return t("Unable to complete action");
        if (!arabic || ARABIC.containsKey(message)) return t(message);
        for (String suffix : new String[]{" is required.", " must be a finite number.", " must be a decimal number."}) {
            if (message.endsWith(suffix)) return t(message.substring(0, message.length() - suffix.length())) + t(suffix);
        }
        String options = " must be one of: ";
        int split = message.indexOf(options);
        if (split >= 0) {
            String values = message.substring(split + options.length()).replaceFirst("\\.$", "");
            return t(message.substring(0, split)) + " يجب أن يكون أحد الخيارات التالية: "
                    + String.join("، ", java.util.Arrays.stream(values.split(", ")).map(UiText::t).toList());
        }
        for (String prefix : new String[]{"This user is linked to ", "This user is referenced by ", "This record is referenced by "}) {
            if (message.startsWith(prefix)) {
                String remaining = message.substring(prefix.length());
                int end = remaining.indexOf(prefix.equals("This user is referenced by ") ? " and must" : ".");
                if (end >= 0) return "السجل مرتبط بقسم «" + t(remaining.substring(0, end)) + "». راجع السجلات المرتبطة أولًا.";
            }
        }
        if (message.contains(" ID must match an existing "))
            return "أدخل معرّفًا لسجل موجود. " + t(message.substring(0, message.indexOf(" ID must match")));
        return "راجع تفاصيل الخطأ: " + message;
    }

    private static Map<String, String> arabicText() {
        Map<String, String> map = new HashMap<>();
        for (String line : DICTIONARY.lines().toList()) {
            int separator = line.indexOf('|');
            if (separator >= 0) map.put(line.substring(0, separator), line.substring(separator + 1));
        }
        return Map.copyOf(map);
    }

    private static final String DICTIONARY = """
Hospital Management System|نظام إدارة المستشفى
APU Medical Centre|المركز الطبي بجامعة APU
Overview|نظرة عامة
Workspace|مساحة العمل
Operations|العمليات
Clinical care|الرعاية الطبية
Finance|المالية
Account|الحساب
My profile|ملفي الشخصي
Appointments|المواعيد
Users & logins|المستخدمون والحسابات
Reports|التقارير
Medical assessments|التقييمات الطبية
Assessment types|أنواع التقييم
Departments|الأقسام
Doctor–manager assignments|تكليف الأطباء بالأقسام
Hospital assets|مرافق المستشفى
Doctor shifts|مناوبات الأطباء
Prescriptions|الوصفات الطبية
Lab / imaging requests|طلبات المختبر والتصوير
Patient feedback|تقييمات المرضى
Insurance networks|شبكات التأمين
Consultation rates|أسعار الاستشارات
Billing invoices|الفواتير
Administrative Staff|مسؤول الإدارة
Medical Manager|مدير طبي
Doctor|طبيب
Patient|مريض
Welcome, %s|مرحبًا، %s
Today's appointments|مواعيد اليوم
Upcoming appointments|المواعيد القادمة
Completed visits|الزيارات المكتملة
Registered users|المستخدمون المسجلون
Managed departments|الأقسام تحت إدارتك
Pending lab / imaging requests|الطلبات الطبية المعلّقة
Net invoiced revenue|صافي الفواتير
Marked paid|الفواتير المسجلة كمدفوعة
Average feedback rating|متوسط تقييم المرضى
Assessments|التقييمات
Quick actions|إجراءات سريعة
View schedule|عرض المواعيد
Book an appointment|حجز موعد
Browse doctor shifts|عرض مناوبات الأطباء
Open reports|فتح التقارير
Manage users|إدارة المستخدمين
Open clinical records|فتح السجلات الطبية
No upcoming appointments|لا توجد مواعيد قادمة
No records found|لا توجد سجلات مطابقة
%d of %d records|%d من %d سجل
My contact details|بيانات الاتصال
Signed in as %s (%s)|تم تسجيل الدخول باسم %s (%s)
Save profile|حفظ الملف الشخصي
Profile saved.|تم حفظ الملف الشخصي.
Log out|تسجيل الخروج
Change password|تغيير كلمة المرور
Export backup|تصدير نسخة احتياطية
Export a local data backup|تصدير نسخة احتياطية محلية
Backup exported.|تم تصدير النسخة الاحتياطية.
Add User|إضافة مستخدم
Add user|إضافة مستخدم
Edit User|تعديل المستخدم
Edit user|تعديل المستخدم
Delete User|حذف المستخدم
Create login|إنشاء حساب دخول
Create user login|إنشاء حساب دخول
Login created.|تم إنشاء حساب الدخول.
Reset password|إعادة تعيين كلمة المرور
Reset password for %s|إعادة تعيين كلمة مرور %s
Enable / disable login|تفعيل أو تعطيل الحساب
Enable login for %s?|هل تريد تفعيل حساب الدخول لـ %s؟
Disable login for %s?|هل تريد تعطيل حساب الدخول لـ %s؟
Delete %s (%s)?|هل تريد حذف %s (%s)؟
Delete this record?|هل تريد حذف هذا السجل؟
Browse slots & book|البحث عن موعد وحجزه
Reschedule|إعادة الجدولة
Cancel booking|إلغاء الحجز
Mark completed|إكمال الزيارة
Mark appointment %s as completed?|هل تريد إكمال الموعد %s؟
Mark appointment %s as cancelled?|هل تريد إلغاء الموعد %s؟
Refresh|تحديث
Refresh report|تحديث التقرير
Add|إضافة
Edit selected|تعديل المحدد
Delete selected|حذف المحدد
Add – %s|إضافة إلى %s
Edit – %s|تعديل سجل من %s
Confirm|تأكيد
Save|حفظ
Cancel|إلغاء
Close|إغلاق
OK|موافق
Yes|نعم
No|لا
Search|بحث
Search records|البحث في السجلات
Select|اختر
Find consultation slots|البحث عن فترات متاحة
Find a new slot|البحث عن موعد بديل
Book selected slot|حجز الفترة المختارة
Confirm reschedule|تأكيد إعادة الجدولة
Available start time|وقت البدء المتاح
Select a completed visit|اختر زيارة مكتملة
No slots for this date|لا توجد فترات متاحة في هذا التاريخ
Current password|كلمة المرور الحالية
New password|كلمة المرور الجديدة
Confirm new password|تأكيد كلمة المرور الجديدة
Password saved.|تم حفظ كلمة المرور.
Sign in|تسجيل الدخول
Sign in to your account|سجّل الدخول إلى حسابك
Register as patient|إنشاء حساب مريض
Patient registration|تسجيل مريض
Create your patient account|إنشاء حساب المريض
First run: create administrator|الإعداد الأولي: إنشاء حساب المسؤول
Create administrator|إنشاء حساب المسؤول
Set up the administrator account|إعداد حساب إدارة النظام
Return to sign in|العودة إلى تسجيل الدخول
Create account|إنشاء الحساب
Exit|خروج
Welcome to HMS|مرحبًا بك في HMS
Manage appointments, clinical records and hospital operations from one place.|إدارة المواعيد والسجلات الطبية وعمليات المستشفى من مكان واحد.
Registration complete. You can now sign in.|اكتمل التسجيل. يمكنك تسجيل الدخول الآن.
Sign-in failed. Check your details or wait a minute after repeated attempts.|تعذّر تسجيل الدخول. تحقق من بياناتك، أو انتظر دقيقة بعد تكرار المحاولات.
Startup error|خطأ في بدء التشغيل
Unable to start the Hospital Management System.|تعذّر بدء تشغيل نظام إدارة المستشفى.
Unable to complete action|تعذّر إكمال العملية
ID|المعرّف
Administrator ID|معرّف المسؤول
Patient ID|معرّف المريض
Doctor ID|معرّف الطبيب
Manager ID|معرّف المدير
Department ID|معرّف القسم
Appointment ID|رقم الموعد
Type ID|معرّف النوع
User ID|معرّف المستخدم
User|مستخدم
Full name|الاسم الكامل
Name|الاسم
Email|البريد الإلكتروني
Phone|الهاتف
Phone number|رقم الهاتف
Username|اسم المستخدم
Password|كلمة المرور
Password (8+ characters)|كلمة المرور (٨ أحرف فأكثر)
Date of birth|تاريخ الميلاد
Date of birth (YYYY-MM-DD)|تاريخ الميلاد (YYYY-MM-DD)
Medical record number|رقم الملف الطبي
License number|رقم الترخيص
License|الترخيص
DOB|الميلاد
MRN|الملف الطبي
Role|الدور
Details|التفاصيل
Specialty|التخصص
Specialization|التخصص
Department|القسم
Date|التاريخ
Date (YYYY-MM-DD)|التاريخ (YYYY-MM-DD)
Time|الوقت
Status|الحالة
Start|البداية
End|النهاية
Type|النوع
Metric|المؤشر
Unit|الوحدة
Low limit|الحد الأدنى
High limit|الحد الأعلى
Base fee|الرسوم الأساسية
Result|النتيجة
Assessment result|نتيجة التقييم
Notes|الملاحظات
Grade|التصنيف
Charge|الرسوم
Medication|الدواء
Dosage|الجرعة
Instructions|التعليمات
Description|الوصف
Rating (1-5)|التقييم (١–٥)
Comment|التعليق
Discount %|نسبة الخصم
Discount|الخصم
Base rate|السعر الأساسي
Gross|الإجمالي
Gross amount|المبلغ الإجمالي
Insurance|التأمين
Discount amount|مبلغ الخصم
Hospital metric|مؤشر المستشفى
Current value|القيمة الحالية
Asset status|حالة المرفق
Request status|حالة الطلب
Invoice status|حالة الفاتورة
Open|مفتوحة
Paid|مدفوعة
Cancelled|ملغى
Booked|محجوز
Completed|مكتمل
Pending|معلّق
In progress|قيد التنفيذ
Available|متاح
Unavailable|غير متاح
Maintenance|صيانة
None|بلا تأمين
Consultation room|غرفة استشارة
Clinic|عيادة
Ward|جناح
Lab|مختبر
Imaging room|غرفة تصوير
X-ray / Imaging|أشعة وتصوير
Below range|أقل من النطاق
Above range|أعلى من النطاق
Within range|ضمن النطاق
Select a row first.|اختر صفًا أولًا.
The new passwords do not match.|كلمتا المرور غير متطابقتين.
Password must contain at least 8 characters.|يجب أن تتكون كلمة المرور من ٨ أحرف على الأقل.
Current password could not be verified.|تعذّر التحقق من كلمة المرور الحالية.
That username is already in use.|اسم المستخدم هذا مستخدم بالفعل.
This user already has a login.|لدى هذا المستخدم حساب دخول بالفعل.
This user has no login.|لا يملك هذا المستخدم حساب دخول.
All users already have a login.|لدى جميع المستخدمين حسابات دخول.
An administrator account already exists.|يوجد حساب مسؤول بالفعل.
The selected ID belongs to a non-administrator user.|المعرّف المحدد يعود لمستخدم غير مسؤول.
Create the user record before creating its login.|أنشئ سجل المستخدم قبل إنشاء حساب دخوله.
Only an administrator can create a staff login.|يمكن للمسؤول فقط إنشاء حساب للموظف.
Only an administrator can create users here.|يمكن للمسؤول فقط إضافة المستخدمين هنا.
Only an administrator can export a backup.|يمكن للمسؤول فقط تصدير نسخة احتياطية.
Only an administrator can manage login access.|يمكن للمسؤول فقط إدارة صلاحية تسجيل الدخول.
Only an administrator can reset a password.|يمكن للمسؤول فقط إعادة تعيين كلمة المرور.
You cannot disable your own login or the last active administrator.|لا يمكنك تعطيل حسابك أو حساب آخر مسؤول نشط.
The last administrator account cannot be deleted.|لا يمكن حذف حساب آخر مسؤول.
The last administrator cannot be changed to another role.|لا يمكن تغيير دور آخر مسؤول.
You cannot change the role of your own active account.|لا يمكنك تغيير دور حسابك النشط.
You can only edit your own contact details.|يمكنك تعديل بيانات الاتصال الخاصة بك فقط.
Only another administrator can delete this user.|يمكن لمسؤول آخر فقط حذف هذا المستخدم.
Enter a valid email address.|أدخل عنوان بريد إلكتروني صالحًا.
Enter a valid phone number (7-20 characters, using digits and common phone symbols).|أدخل رقم هاتف صالحًا من ٧ إلى ٢٠ خانة.
Phone number must contain at least seven digits.|يجب أن يتضمن رقم الهاتف سبعة أرقام على الأقل.
Date of birth cannot be in the future.|لا يمكن أن يكون تاريخ الميلاد في المستقبل.
That medical record number is already in use.|رقم الملف الطبي مستخدم بالفعل.
A user with this ID already exists.|يوجد مستخدم بهذا المعرّف بالفعل.
An appointment with this ID already exists.|يوجد موعد بهذا الرقم بالفعل.
That ID already exists.|هذا المعرّف مستخدم بالفعل.
Record identifiers cannot be changed.|لا يمكن تعديل معرّف السجل.
Record was not found.|السجل غير موجود.
User was not found.|المستخدم غير موجود.
Appointment was not found.|الموعد غير موجود.
Choose a valid user role.|اختر دورًا صالحًا للمستخدم.
Choose an existing department ID.|اختر معرّف قسم موجود.
Choose an existing assessment type.|اختر نوع تقييم موجودًا.
This appointment is already closed.|هذا الموعد مغلق بالفعل.
This appointment has not started yet.|لم يبدأ هذا الموعد بعد.
A completed appointment must be retained.|يجب الاحتفاظ بسجل الموعد المكتمل.
A completed appointment cannot be changed.|لا يمكن تعديل موعد مكتمل.
Select an available slot from the doctor's roster.|اختر فترة متاحة من مناوبات الطبيب.
No free 30-minute slots are rostered for that doctor and date.|لا توجد فترات متاحة مدتها ٣٠ دقيقة لهذا الطبيب في التاريخ المحدد.
There are no doctors registered yet.|لا يوجد أطباء مسجلون بعد.
There are no patients registered yet.|لا يوجد مرضى مسجلون بعد.
A new booking must be for a future date and time.|يجب أن يكون الحجز الجديد في تاريخ ووقت لاحقين.
Only an upcoming booking can be rescheduled.|يمكن إعادة جدولة المواعيد القادمة فقط.
Only the assigned doctor or an administrator can complete this appointment.|يمكن للطبيب المعيّن أو المسؤول فقط إكمال هذا الموعد.
This account cannot book for this patient.|لا يمكن لهذا الحساب الحجز لهذا المريض.
This appointment cannot be cancelled by this account.|لا يمكن لهذا الحساب إلغاء هذا الموعد.
This patient or doctor already has a booked appointment during that 30-minute slot.|لدى المريض أو الطبيب موعد محجوز في هذه الفترة.
This doctor already has an overlapping shift on that date.|لدى الطبيب مناوبة متداخلة في التاريخ المحدد.
Shift end must be later than shift start.|يجب أن تنتهي المناوبة بعد وقت بدايتها.
Assign the doctor to this department and manager before creating a shift.|عيّن الطبيب إلى القسم ومديره قبل إنشاء المناوبة.
You can only roster doctors in departments you manage.|يمكنك جدولة الأطباء في الأقسام التي تديرها فقط.
Reschedule or cancel the affected bookings before changing this shift.|أعد جدولة الحجوزات المتأثرة أو ألغها قبل تعديل المناوبة.
Reschedule or cancel the affected bookings before deleting this shift.|أعد جدولة الحجوزات المتأثرة أو ألغها قبل حذف المناوبة.
Remove this doctor's shifts before changing the assignment.|أزل مناوبات الطبيب قبل تغيير تكليفه.
This assignment is used by a doctor shift. Remove those shifts first.|هذا التكليف مرتبط بمناوبة. أزل المناوبات المرتبطة أولًا.
The selected medical manager must manage the selected department.|يجب أن يكون المدير الطبي المحدد مسؤولًا عن القسم المحدد.
The doctor's specialization must match the department specialty.|يجب أن يتوافق تخصص الطبيب مع تخصص القسم.
Update or remove this department's doctor assignments before changing its manager or specialty.|حدّث تكليفات الأطباء في هذا القسم أو أزلها قبل تغيير مديره أو تخصصه.
Feedback must refer to a completed appointment for this patient and doctor.|يجب أن يرتبط التقييم بموعد مكتمل لهذا المريض والطبيب.
Feedback has already been submitted for this appointment.|تم تقديم تقييم لهذا الموعد بالفعل.
Select a completed appointment for this patient and doctor.|اختر موعدًا مكتملًا يخص هذا المريض والطبيب.
Rating must be from 1 to 5.|يجب أن يكون التقييم من ١ إلى ٥.
Choose an accepted insurance network or enter None.|اختر شبكة تأمين معتمدة أو أدخل None عند عدم وجود تأمين.
Insurance IDs and names must be unique.|يجب أن تكون معرّفات التأمين وأسماء شبكاته فريدة.
Insurance discount must be between 0 and 100 percent.|يجب أن يكون خصم التأمين بين ٠ و١٠٠٪.
None is reserved for uninsured invoices.|الخيار None مخصص للفواتير بلا تأمين.
A historical invoice refers to this insurance by name. Keep the existing name.|هناك فاتورة سابقة تشير إلى شبكة التأمين باسمها. احتفظ بالاسم الأصلي.
Amount cannot be negative.|لا يمكن أن يكون المبلغ سالبًا.
Rate cannot be negative.|لا يمكن أن يكون السعر سالبًا.
Base fee cannot be negative.|لا يمكن أن تكون الرسوم الأساسية سالبة.
High limit must be greater than low limit.|يجب أن يزيد الحد الأعلى على الحد الأدنى.
A paid invoice must be retained.|يجب الاحتفاظ بالفاتورة المدفوعة.
A paid invoice cannot be changed.|لا يمكن تعديل فاتورة مدفوعة.
Enter the invoice amount. Automatic rates require one assigned department with a configured rate.|أدخل مبلغ الفاتورة. يتطلب السعر التلقائي قسمًا واحدًا معيّنًا للطبيب وله سعر محدد.
Choose Consultation room, Clinic, Ward, Lab, or Imaging room.|اختر غرفة استشارة أو عيادة أو جناحًا أو مختبرًا أو غرفة تصوير.
Request type must be Lab or X-ray / Imaging.|يجب أن يكون نوع الطلب مختبرًا أو أشعة وتصويرًا.
Date must use YYYY-MM-DD.|أدخل التاريخ بصيغة YYYY-MM-DD.
Appointment date must use YYYY-MM-DD.|أدخل تاريخ الموعد بصيغة YYYY-MM-DD.
Date of birth must use YYYY-MM-DD.|أدخل تاريخ الميلاد بصيغة YYYY-MM-DD.
Time must use HH:MM.|أدخل الوقت بصيغة HH:MM.
Appointment time must use HH:MM (24-hour time).|أدخل وقت الموعد بصيغة HH:MM بنظام ٢٤ ساعة.
Doctor ID must belong to an existing doctor.|أدخل معرّف طبيب مسجل.
Patient ID must belong to an existing patient.|أدخل معرّف مريض مسجل.
A user with appointments as a doctor must remain a doctor.|يجب أن يحتفظ المستخدم المرتبط بمواعيد كطبيب بدوره.
A user with appointments as a patient must remain a patient.|يجب أن يحتفظ المستخدم المرتبط بمواعيد كمريض بدوره.
This user is linked to an appointment. Delete or reassign that appointment first.|هذا المستخدم مرتبط بموعد. راجع الموعد المرتبط أولًا.
Your role cannot add records in this section.|دورك لا يسمح بإضافة سجلات في هذا القسم.
Your role cannot edit records in this section.|دورك لا يسمح بتعديل سجلات هذا القسم.
Your role cannot delete records in this section.|دورك لا يسمح بحذف سجلات هذا القسم.
You cannot edit this record.|لا تملك صلاحية تعديل هذا السجل.
You cannot delete this record.|لا تملك صلاحية حذف هذا السجل.
These records changed since opening HMS. Reopen the application before saving.|تغيّرت السجلات منذ فتح البرنامج. أعد فتحه قبل الحفظ.
User records changed since opening HMS. Reopen the application before saving.|تغيّرت سجلات المستخدمين. أعد فتح البرنامج قبل الحفظ.
This data folder is already open in another HMS window.|مجلد البيانات مفتوح بالفعل في نافذة أخرى لبرنامج HMS.
Another HMS process is saving records. Try again.|تجري عملية حفظ من نسخة أخرى. حاول مجددًا.
The form has an incorrect number of fields.|عدد الحقول في النموذج غير صحيح.
Status must be Booked, Completed, or Cancelled.|يجب أن تكون الحالة محجوزًا أو مكتملًا أو ملغى.
 is required.| حقل مطلوب.
 must be a finite number.| يجب أن يكون رقمًا صالحًا.
 must be a decimal number.| يجب أن يكون رقمًا عشريًا.
""";
}
