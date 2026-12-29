package sh.omp.app.screen

/**
 * Apps the agent may neither read nor touch: they grant permissions, install software, move money or show secrets.
 * The list cannot be complete, so the user is also told to switch control off before using such apps.
 */
object BlockedApps {
    private val exact = setOf(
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
        // Money.
        "viva.republica.toss", "nh.smart.banking", "com.hanabank.oqf", "com.hanaskcard.paycla",
        "com.kbstar.kbbank", "com.shinhan.sbanking", "com.kakaobank.channel", "com.kbankwith.smartbank",
        "com.naverfin.payapp", "com.nhnent.payapp", "com.kakaopay.app", "com.samsung.android.spay",
        "com.google.android.apps.walletnfcrel", "kvp.jjy.MispAndroid320",
    )
    private val families = listOf("com.samsung.android.samsungpass", "com.wooribank.")

    operator fun contains(packageName: String) = packageName in exact || families.any(packageName::startsWith)
}
