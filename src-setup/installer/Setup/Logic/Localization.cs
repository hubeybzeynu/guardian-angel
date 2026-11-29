// Wizard text in several languages. The legal documents themselves are English only (see the draft notice).
// NOTE: non-English strings are first drafts and need review by native speakers before release.
namespace FileLink.Setup;

public sealed record SetupLanguage(string Code, string NativeName, bool Rtl);

public static class Localization
{
    public static readonly IReadOnlyList<SetupLanguage> Languages = new SetupLanguage[]
    {
        new("en", "English", false),
        new("es", "Español", false),
        new("fr", "Français", false),
        new("ar", "العربية", true),
        new("am", "አማርኛ", false),
    };

    public static readonly string[] Keys =
    {
        "title", "choose_language", "next", "back", "install", "cancel", "finish",
        "welcome_title", "welcome_body", "docs_title", "docs_body", "doc_eula", "doc_privacy", "doc_aup", "doc_perms",
        "accept_doc", "draft_notice", "accept_all_needed",
        "options_title", "opt_folder", "opt_browse", "opt_desktop", "opt_startmenu", "opt_command", "opt_cli", "opt_startup", "opt_context", "opt_admin_note",
        "progress_title", "progress_body", "downloading", "done_title", "done_body", "launch_now",
        "err_cancelled", "err_busy", "err_failed", "err_download", "err_title", "reboot_needed", "folder_problem",
    };

    private static readonly Dictionary<string, Dictionary<string, string>> Table = Build();

    public static string Get(string lang, string key)
    {
        if (Table.TryGetValue(lang, out var d) && d.TryGetValue(key, out var v) && v.Length > 0) return v;
        return Table["en"].TryGetValue(key, out var en) ? en : key;
    }

    public static bool IsRtl(string lang) => Languages.FirstOrDefault(l => l.Code == lang)?.Rtl ?? false;

    private static Dictionary<string, Dictionary<string, string>> Build()
    {
        var en = new Dictionary<string, string>
        {
            ["title"] = "FileLink Setup",
            ["choose_language"] = "Choose your language",
            ["next"] = "Next", ["back"] = "Back", ["install"] = "Install", ["cancel"] = "Cancel", ["finish"] = "Finish",
            ["welcome_title"] = "Welcome to FileLink",
            ["welcome_body"] = "This wizard installs FileLink on this PC. You will read and accept four documents, choose a few options, and Windows will ask for administrator permission once, to install under Program Files.",
            ["docs_title"] = "Documents you need to accept",
            ["docs_body"] = "Read each document, then tick the box under it. You cannot continue until all four are accepted.",
            ["doc_eula"] = "Licence agreement", ["doc_privacy"] = "Privacy notice", ["doc_aup"] = "Acceptable use policy", ["doc_perms"] = "Permissions",
            ["accept_doc"] = "I have read and accept: {0}",
            ["draft_notice"] = "DRAFT legal text, not yet legally reviewed. Available in English only.",
            ["accept_all_needed"] = "Accept all four documents to continue.",
            ["options_title"] = "Installation options",
            ["opt_folder"] = "Install folder", ["opt_browse"] = "Browse…",
            ["opt_desktop"] = "Desktop shortcut", ["opt_startmenu"] = "Start Menu shortcut",
            ["opt_command"] = "Add the \"filelink\" command (PATH) so it can be typed in a terminal",
            ["opt_cli"] = "Also install the FileLink command line (type \"filelinkcli\" in Command Prompt or PowerShell; needs Node.js)",
            ["opt_startup"] = "Start FileLink in the background when I sign in to Windows",
            ["opt_context"] = "Add \"Send with FileLink\" to the Explorer right-click menu",
            ["opt_admin_note"] = "Installing under Program Files needs administrator permission. FileLink itself runs without it.",
            ["progress_title"] = "Installing FileLink",
            ["progress_body"] = "Windows may ask for administrator permission. Please wait; this usually takes under a minute.",
            ["downloading"] = "Downloading FileLink and the command line… {0}%",
            ["done_title"] = "FileLink is installed",
            ["done_body"] = "You can start it from the Start Menu or by typing \"filelink\" in Win+R.",
            ["launch_now"] = "Start FileLink now",
            ["err_cancelled"] = "The installation was cancelled (or administrator permission was declined). Nothing was installed.",
            ["err_busy"] = "Another installation is running. Finish it, then try again.",
            ["err_failed"] = "The installation failed (code {0}). A log was saved at {1}.",
            ["reboot_needed"] = "FileLink is installed. Windows needs a restart to finish.",
            ["folder_problem"] = "Install folder: {0}",
            ["err_download"] = "FileLink could not be downloaded ({0}). Check your internet connection and try again. If it keeps failing, download FileLink.msi from the FileLink website, put it next to this setup file and run Setup again. Nothing was installed.",
            ["err_title"] = "Installation did not finish",
        };
        var es = new Dictionary<string, string>
        {
            ["title"] = "Instalación de FileLink", ["choose_language"] = "Elige tu idioma",
            ["next"] = "Siguiente", ["back"] = "Atrás", ["install"] = "Instalar", ["cancel"] = "Cancelar", ["finish"] = "Finalizar",
            ["welcome_title"] = "Te damos la bienvenida a FileLink",
            ["welcome_body"] = "Este asistente instala FileLink en este PC. Leerás y aceptarás cuatro documentos, elegirás algunas opciones y Windows pedirá permiso de administrador una vez, para instalar en Archivos de programa.",
            ["docs_title"] = "Documentos que debes aceptar",
            ["docs_body"] = "Lee cada documento y marca la casilla de debajo. No podrás continuar hasta aceptar los cuatro.",
            ["doc_eula"] = "Contrato de licencia", ["doc_privacy"] = "Aviso de privacidad", ["doc_aup"] = "Política de uso aceptable", ["doc_perms"] = "Permisos",
            ["accept_doc"] = "He leído y acepto: {0}",
            ["draft_notice"] = "BORRADOR legal, aún sin revisión jurídica. Solo disponible en inglés.",
            ["accept_all_needed"] = "Acepta los cuatro documentos para continuar.",
            ["options_title"] = "Opciones de instalación",
            ["opt_folder"] = "Carpeta de instalación", ["opt_browse"] = "Examinar…",
            ["opt_desktop"] = "Acceso directo en el escritorio", ["opt_startmenu"] = "Acceso directo en el menú Inicio",
            ["opt_command"] = "Añadir el comando \"filelink\" (PATH) para escribirlo en una terminal",
            ["opt_cli"] = "Instalar también la línea de comandos de FileLink (escribe \"filelinkcli\" en CMD o PowerShell; requiere Node.js)",
            ["opt_startup"] = "Iniciar FileLink en segundo plano al iniciar sesión en Windows",
            ["opt_context"] = "Añadir \"Send with FileLink\" al menú contextual del Explorador",
            ["opt_admin_note"] = "Instalar en Archivos de programa requiere permiso de administrador. FileLink se ejecuta sin él.",
            ["progress_title"] = "Instalando FileLink",
            ["progress_body"] = "Windows puede pedir permiso de administrador. Espera; suele tardar menos de un minuto.",
            ["downloading"] = "Descargando FileLink y la línea de comandos… {0}%",
            ["done_title"] = "FileLink está instalado",
            ["done_body"] = "Puedes abrirlo desde el menú Inicio o escribiendo \"filelink\" en Win+R.",
            ["launch_now"] = "Iniciar FileLink ahora",
            ["err_cancelled"] = "La instalación se canceló (o se rechazó el permiso de administrador). No se instaló nada.",
            ["err_busy"] = "Hay otra instalación en curso. Termínala e inténtalo de nuevo.",
            ["err_failed"] = "La instalación falló (código {0}). Se guardó un registro en {1}.",
            ["reboot_needed"] = "FileLink está instalado. Windows necesita reiniciarse para terminar.",
            ["folder_problem"] = "Carpeta de instalación: {0}",
            ["err_download"] = "No se pudo descargar FileLink ({0}). Comprueba tu conexión a internet e inténtalo de nuevo. Si sigue fallando, descarga FileLink.msi del sitio web de FileLink, colócalo junto a este instalador y vuelve a ejecutarlo. No se instaló nada.",
            ["err_title"] = "La instalación no se completó",
        };
        var fr = new Dictionary<string, string>
        {
            ["title"] = "Installation de FileLink", ["choose_language"] = "Choisissez votre langue",
            ["next"] = "Suivant", ["back"] = "Précédent", ["install"] = "Installer", ["cancel"] = "Annuler", ["finish"] = "Terminer",
            ["welcome_title"] = "Bienvenue dans FileLink",
            ["welcome_body"] = "Cet assistant installe FileLink sur ce PC. Vous lirez et accepterez quatre documents, choisirez quelques options, et Windows demandera une fois l'autorisation administrateur pour installer dans Program Files.",
            ["docs_title"] = "Documents à accepter",
            ["docs_body"] = "Lisez chaque document, puis cochez la case en dessous. Vous ne pourrez continuer qu'après avoir accepté les quatre.",
            ["doc_eula"] = "Contrat de licence", ["doc_privacy"] = "Avis de confidentialité", ["doc_aup"] = "Politique d'utilisation acceptable", ["doc_perms"] = "Autorisations",
            ["accept_doc"] = "J'ai lu et j'accepte : {0}",
            ["draft_notice"] = "BROUILLON juridique, pas encore relu par un juriste. Disponible en anglais uniquement.",
            ["accept_all_needed"] = "Acceptez les quatre documents pour continuer.",
            ["options_title"] = "Options d'installation",
            ["opt_folder"] = "Dossier d'installation", ["opt_browse"] = "Parcourir…",
            ["opt_desktop"] = "Raccourci sur le Bureau", ["opt_startmenu"] = "Raccourci dans le menu Démarrer",
            ["opt_command"] = "Ajouter la commande \"filelink\" (PATH) pour la taper dans un terminal",
            ["opt_cli"] = "Installer aussi la ligne de commande FileLink (tapez \"filelinkcli\" dans CMD ou PowerShell ; Node.js requis)",
            ["opt_startup"] = "Démarrer FileLink en arrière-plan à l'ouverture de session Windows",
            ["opt_context"] = "Ajouter \"Send with FileLink\" au menu contextuel de l'Explorateur",
            ["opt_admin_note"] = "L'installation dans Program Files nécessite l'autorisation administrateur. FileLink s'exécute sans elle.",
            ["progress_title"] = "Installation de FileLink",
            ["progress_body"] = "Windows peut demander l'autorisation administrateur. Patientez, cela prend en général moins d'une minute.",
            ["downloading"] = "Téléchargement de FileLink et de la ligne de commande… {0}%",
            ["done_title"] = "FileLink est installé",
            ["done_body"] = "Lancez-le depuis le menu Démarrer ou en tapant \"filelink\" dans Win+R.",
            ["launch_now"] = "Lancer FileLink maintenant",
            ["err_cancelled"] = "L'installation a été annulée (ou l'autorisation administrateur refusée). Rien n'a été installé.",
            ["err_busy"] = "Une autre installation est en cours. Terminez-la puis réessayez.",
            ["err_failed"] = "L'installation a échoué (code {0}). Un journal a été enregistré dans {1}.",
            ["reboot_needed"] = "FileLink est installé. Windows doit redémarrer pour terminer.",
            ["folder_problem"] = "Dossier d'installation : {0}",
            ["err_download"] = "FileLink n'a pas pu être téléchargé ({0}). Vérifiez votre connexion Internet et réessayez. Si cela échoue encore, téléchargez FileLink.msi depuis le site FileLink, placez-le à côté de ce programme d'installation et relancez-le. Rien n'a été installé.",
            ["err_title"] = "L'installation n'a pas abouti",
        };
        var ar = new Dictionary<string, string>
        {
            ["title"] = "إعداد FileLink", ["choose_language"] = "اختر لغتك",
            ["next"] = "التالي", ["back"] = "رجوع", ["install"] = "تثبيت", ["cancel"] = "إلغاء", ["finish"] = "إنهاء",
            ["welcome_title"] = "مرحبًا بك في FileLink",
            ["welcome_body"] = "يقوم هذا المعالج بتثبيت FileLink على هذا الحاسوب. ستقرأ أربع وثائق وتوافق عليها، وتختار بعض الخيارات، وسيطلب Windows إذن المسؤول مرة واحدة للتثبيت في Program Files.",
            ["docs_title"] = "وثائق يجب أن توافق عليها",
            ["docs_body"] = "اقرأ كل وثيقة ثم ضع علامة في المربع أسفلها. لا يمكنك المتابعة قبل الموافقة على الوثائق الأربع.",
            ["doc_eula"] = "اتفاقية الترخيص", ["doc_privacy"] = "إشعار الخصوصية", ["doc_aup"] = "سياسة الاستخدام المقبول", ["doc_perms"] = "الأذونات",
            ["accept_doc"] = "قرأتُ وأوافق على: {0}",
            ["draft_notice"] = "مسودة قانونية لم تُراجع قانونيًا بعد. متاحة بالإنجليزية فقط.",
            ["accept_all_needed"] = "وافق على الوثائق الأربع للمتابعة.",
            ["options_title"] = "خيارات التثبيت",
            ["opt_folder"] = "مجلد التثبيت", ["opt_browse"] = "استعراض…",
            ["opt_desktop"] = "اختصار على سطح المكتب", ["opt_startmenu"] = "اختصار في قائمة ابدأ",
            ["opt_command"] = "إضافة الأمر \"filelink\" (PATH) لكتابته في الطرفية",
            ["opt_cli"] = "تثبيت سطر أوامر FileLink أيضاً (اكتب \"filelinkcli\" في CMD أو PowerShell؛ يتطلب Node.js)",
            ["opt_startup"] = "تشغيل FileLink في الخلفية عند تسجيل الدخول إلى Windows",
            ["opt_context"] = "إضافة \"Send with FileLink\" إلى قائمة النقر بزر الماوس الأيمن في المستكشف",
            ["opt_admin_note"] = "التثبيت في Program Files يتطلب إذن المسؤول. يعمل FileLink نفسه بدونه.",
            ["progress_title"] = "جارٍ تثبيت FileLink",
            ["progress_body"] = "قد يطلب Windows إذن المسؤول. يرجى الانتظار؛ يستغرق ذلك عادةً أقل من دقيقة.",
            ["downloading"] = "جارٍ تنزيل FileLink وسطر الأوامر… {0}%",
            ["done_title"] = "تم تثبيت FileLink",
            ["done_body"] = "يمكنك تشغيله من قائمة ابدأ أو بكتابة \"filelink\" في Win+R.",
            ["launch_now"] = "تشغيل FileLink الآن",
            ["err_cancelled"] = "أُلغي التثبيت (أو رُفض إذن المسؤول). لم يتم تثبيت أي شيء.",
            ["err_busy"] = "هناك تثبيت آخر قيد التشغيل. أنهِه ثم حاول مرة أخرى.",
            ["err_failed"] = "فشل التثبيت (الرمز {0}). حُفظ سجل في {1}.",
            ["reboot_needed"] = "تم تثبيت FileLink. يحتاج Windows إلى إعادة التشغيل لإكمال العملية.",
            ["folder_problem"] = "مجلد التثبيت: {0}",
            ["err_download"] = "تعذّر تنزيل FileLink ({0}). تحقق من اتصالك بالإنترنت وحاول مرة أخرى. إذا استمر الفشل، نزّل FileLink.msi من موقع FileLink وضعه بجانب ملف الإعداد هذا ثم شغّل الإعداد مجددًا. لم يتم تثبيت أي شيء.",
            ["err_title"] = "لم يكتمل التثبيت",
        };
        var am = new Dictionary<string, string>
        {
            ["title"] = "የFileLink ማዋቀሪያ", ["choose_language"] = "ቋንቋዎን ይምረጡ",
            ["next"] = "ቀጣይ", ["back"] = "ተመለስ", ["install"] = "ጫን", ["cancel"] = "ሰርዝ", ["finish"] = "ጨርስ",
            ["welcome_title"] = "ወደ FileLink እንኳን በደህና መጡ",
            ["welcome_body"] = "ይህ አዋቂ FileLinkን በዚህ ኮምፒውተር ላይ ይጭናል። አራት ሰነዶችን ያነባሉ እና ይቀበላሉ፣ ጥቂት አማራጮችን ይመርጣሉ፣ እና ዊንዶውስ በProgram Files ለመጫን አንድ ጊዜ የአስተዳዳሪ ፈቃድ ይጠይቃል።",
            ["docs_title"] = "መቀበል ያለብዎት ሰነዶች",
            ["docs_body"] = "እያንዳንዱን ሰነድ ያንብቡ፣ ከዚያ ከስር ያለውን ሳጥን ምልክት ያድርጉ። አራቱንም እስኪቀበሉ መቀጠል አይችሉም።",
            ["doc_eula"] = "የፈቃድ ስምምነት", ["doc_privacy"] = "የግላዊነት ማስታወቂያ", ["doc_aup"] = "ተቀባይነት ያለው አጠቃቀም ፖሊሲ", ["doc_perms"] = "ፈቃዶች",
            ["accept_doc"] = "አንብቤያለሁ እና እቀበላለሁ፦ {0}",
            ["draft_notice"] = "ረቂቅ የሕግ ጽሑፍ፣ እስካሁን በሕግ አልተገመገመም። በእንግሊዝኛ ብቻ ይገኛል።",
            ["accept_all_needed"] = "ለመቀጠል አራቱንም ሰነዶች ይቀበሉ።",
            ["options_title"] = "የመጫን አማራጮች",
            ["opt_folder"] = "የመጫኛ አቃፊ", ["opt_browse"] = "ያስሱ…",
            ["opt_desktop"] = "የዴስክቶፕ አቋራጭ", ["opt_startmenu"] = "የጀምር ምናሌ አቋራጭ",
            ["opt_command"] = "በተርሚናል ለመተየብ የ\"filelink\" ትዕዛዝን (PATH) ጨምር",
            ["opt_cli"] = "የFileLink ትዕዛዝ መስመርንም ጫን (በCMD ወይም PowerShell \"filelinkcli\" ይተይቡ፤ Node.js ያስፈልጋል)",
            ["opt_startup"] = "ወደ ዊንዶውስ ስገባ FileLinkን ከበስተጀርባ ጀምር",
            ["opt_context"] = "\"Send with FileLink\"ን ወደ የኤክስፕሎረር ቀኝ-ጠቅታ ምናሌ ጨምር",
            ["opt_admin_note"] = "በProgram Files ውስጥ መጫን የአስተዳዳሪ ፈቃድ ይፈልጋል። FileLink ራሱ ያለ እሱ ይሰራል።",
            ["progress_title"] = "FileLinkን በመጫን ላይ",
            ["progress_body"] = "ዊንዶውስ የአስተዳዳሪ ፈቃድ ሊጠይቅ ይችላል። እባክዎ ይጠብቁ፤ ብዙውን ጊዜ ከአንድ ደቂቃ በታች ይወስዳል።",
            ["downloading"] = "FileLink እና የትዕዛዝ መስመሩን በማውረድ ላይ… {0}%",
            ["done_title"] = "FileLink ተጭኗል",
            ["done_body"] = "ከጀምር ምናሌ ወይም በWin+R ውስጥ \"filelink\" በመተየብ ማስጀመር ይችላሉ።",
            ["launch_now"] = "FileLinkን አሁን ጀምር",
            ["err_cancelled"] = "መጫኑ ተሰርዟል (ወይም የአስተዳዳሪ ፈቃድ ተከልክሏል)። ምንም አልተጫነም።",
            ["err_busy"] = "ሌላ መጫን እየሄደ ነው። ጨርሰው እንደገና ይሞክሩ።",
            ["err_failed"] = "መጫኑ አልተሳካም (ኮድ {0})። ምዝግብ ማስታወሻ በ{1} ተቀምጧል።",
            ["reboot_needed"] = "FileLink ተጭኗል። ለማጠናቀቅ ዊንዶውስ እንደገና መጀመር አለበት።",
            ["folder_problem"] = "የመጫኛ አቃፊ፦ {0}",
            ["err_download"] = "FileLink ማውረድ አልተቻለም ({0})። የበይነመረብ ግንኙነትዎን ያረጋግጡ እና እንደገና ይሞክሩ። ከቀጠለ FileLink.msi ከFileLink ድር ጣቢያ አውርደው ከዚህ የማዋቀሪያ ፋይል አጠገብ ያስቀምጡ እና ማዋቀሪያውን እንደገና ያሂዱ። ምንም አልተጫነም።",
            ["err_title"] = "መጫኑ አልተጠናቀቀም",
        };
        return new() { ["en"] = en, ["es"] = es, ["fr"] = fr, ["ar"] = ar, ["am"] = am };
    }
}
