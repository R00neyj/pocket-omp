package sh.omp.helper.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Base64
import org.json.JSONObject

/** The one way in, for the omp app alone. While it holds the provider, Android keeps this process running. */
class Gate : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val helper = context!!.applicationContext as Helper
        val packages = helper.packageManager
        val caller = Binder.getCallingUid()
        // The same signer is not enough by itself: it also has to be the app the user gives tasks to.
        if (packages.checkSignatures(caller, Process.myUid()) != PackageManager.SIGNATURE_MATCH ||
            packages.getPackagesForUid(caller).orEmpty().none { it in CALLERS }
        ) throw SecurityException("Not for this app")
        val identity = Binder.clearCallingIdentity()
        try {
            // An omp app from before this sends none.
            extras?.getBinder("alive")?.let(helper.screen::closeAfter)
            val reply = helper.screen.answer(JSONObject(arg!!).put("do", method))
            val picture = reply.remove("jpeg") as String?
            return Bundle().apply {
                putString("reply", reply.toString())
                if (picture != null) putByteArray("jpeg", Base64.decode(picture, Base64.NO_WRAP))
            }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        val CALLERS = setOf("sh.omp.app", "sh.omp.dev")
    }
}
