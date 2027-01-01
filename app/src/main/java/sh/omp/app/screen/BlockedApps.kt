package sh.omp.app.screen

/**
 * Apps that grant permissions, install software, move money or show secrets. The agent may neither see their
 * screens nor touch them, ever. Of the money apps alone the user may share the notifications: [mayReadNotices]
 * answers that and nothing else, [mayTouch] everything about the screen.
 * The list cannot be complete, so the user is also told to switch control off before using such apps.
 */
object BlockedApps {
    private val closed = setOf(
        // This app and its test build: one could press the other's approvals.
        "sh.omp.app", "sh.omp.dev",
        // What holds the key to the hidden screen and asks about the apps on it, and others that give shell rights.
        "sh.omp.helper", "sh.omp.helper.dev", "moe.shizuku.privileged.api", "com.kilon.agentvscreen",
        // Permissions, installs and the shell. Wireless debugging alone would lift every other limit.
        "com.android.settings", "com.android.systemui", "com.android.shell", "com.android.credentialmanager",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller", "com.samsung.android.packageinstaller",
        "com.android.vending", "com.sec.android.app.samsungapps", "org.fdroid.fdroid", "com.termux",
        "com.samsung.knox.securefolder", "com.samsung.android.kgclient",
        // Codes and passwords.
        "com.google.android.apps.authenticator2", "com.azure.authenticator", "com.authy.authy",
        "com.x8bit.bitwarden", "com.agilebits.onepassword", "com.samsung.android.authfw",
        "com.samsung.android.messaging", "com.google.android.apps.messaging",
    )
    private val money = setOf(
        "viva.republica.toss", "nh.smart.banking", "com.hanabank.oqf", "com.hanaskcard.paycla",
        "com.kbstar.kbbank", "com.shinhan.sbanking", "com.kakaobank.channel", "com.kbankwith.smartbank",
        "com.naverfin.payapp", "com.nhnent.payapp", "com.kakaopay.app", "com.samsung.android.spay",
        "com.google.android.apps.walletnfcrel", "kvp.jjy.MispAndroid320",
    )
    private const val CLOSED_FAMILY = "com.samsung.android.samsungpass"
    private const val MONEY_FAMILY = "com.wooribank."

    private fun closed(app: String) = app in closed || app.startsWith(CLOSED_FAMILY)

    /** A bank or payment app: blocked, except that its notifications may be shared after a warning. */
    fun isMoney(app: String) = app in money || app.startsWith(MONEY_FAMILY)

    /** Whether the screen tools may see or operate [app]. */
    fun mayTouch(app: String) = !closed(app) && !isMoney(app)

    /** Whether the user may share [app]'s notifications. For a money app that takes their confirmation. */
    fun mayReadNotices(app: String) = !closed(app)

    /** What a screen tool says instead of acting on [app], or null when it may. [self] is this app. */
    fun refusal(app: String, self: String): String? = when {
        app == self -> "The omp app itself is on screen and cannot be read or controlled. Open the target app with app_open or press home."
        !mayTouch(app) -> "$app is off limits: it handles permissions, payments or secrets. Ask the user to do this step."
        else -> null
    }
}
