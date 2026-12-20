package app.kavach.guard.core

/**
 * Apps whose use during a call with an unknown number is a scam signal.
 * Keep in sync with <queries> in AndroidManifest.xml (needed to see if they are installed).
 */
object AppPackages {
    val BANKING: Map<String, String> = linkedMapOf(
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "com.phonepe.app" to "PhonePe",
        "net.one97.paytm" to "Paytm",
        "in.org.npci.upiapp" to "BHIM",
        "com.sbi.lotusintouch" to "SBI YONO",
        "com.sbi.SBIFreedomPlus" to "SBI YONO Lite",
        "com.snapwork.hdfc" to "HDFC Bank",
        "com.hdfcbank.payzapp" to "HDFC PayZapp",
        "com.csam.icici.bank.imobile" to "ICICI iMobile",
        "com.axis.mobile" to "Axis Mobile",
        "com.msf.kbank.mobile" to "Kotak",
        "com.pnb.pnbone" to "PNB ONE",
        "com.bankofbaroda.mconnect" to "Bank of Baroda bob World",
    )

    val REMOTE: Map<String, String> = linkedMapOf(
        "com.anydesk.anydeskandroid" to "AnyDesk",
        "com.teamviewer.teamviewer.market.mobile" to "TeamViewer",
        "com.teamviewer.quicksupport.market" to "TeamViewer QuickSupport",
        "com.carriez.flutter_hbb" to "RustDesk",
        "com.sand.airdroid" to "AirDroid",
        "com.sand.airdroidbiz" to "AirDroid Business",
    )

    fun label(pkg: String?): String? = pkg?.let { BANKING[it] ?: REMOTE[it] }
    fun isBanking(pkg: String?) = pkg != null && pkg in BANKING
    fun isRemote(pkg: String?) = pkg != null && pkg in REMOTE
}
