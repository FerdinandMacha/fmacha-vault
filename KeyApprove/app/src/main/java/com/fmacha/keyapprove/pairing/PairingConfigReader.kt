package com.fmacha.keyapprove.pairing

import android.content.Context
import android.net.Uri
import java.io.IOException

fun interface PairingConfigReader {
    fun read(uri: Uri): String
}

class AndroidPairingConfigReader(context: Context) : PairingConfigReader {
    private val contentResolver = context.applicationContext.contentResolver

    override fun read(uri: Uri): String {
        val stream = contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open selected pairing config")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}
