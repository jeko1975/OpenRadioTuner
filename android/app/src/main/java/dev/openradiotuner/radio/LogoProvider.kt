package dev.openradiotuner.radio

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException

/** I loghi per Android Auto, che li chiede uno per uno mentre si sfoglia ([Browse]). Solo lettura, solo immagini. */
class LogoProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/webp"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("sola lettura")
        val id = uri.lastPathSegment.orEmpty()
        val f = RadioLogos.file(context!!, id, Browse.known(id)) ?: throw FileNotFoundException(id)
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun insert(uri: Uri, v: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        fun uri(id: String): Uri = Uri.parse("content://dev.openradiotuner.logos/").buildUpon().appendPath(id).build()
    }
}
