package com.dautovri.bitecurve.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import com.dautovri.bitecurve.BuildConfig

/** The Settings rows that leave the app: rating, feedback by mail and Play promo codes. */
object StoreLinks {
    const val redeem = "https://play.google.com/redeem"
    const val feedbackAddress = "dautovri@outlook.com"
    const val feedbackSubject = "BiteCurve feedback"

    /** The app and Android versions and nothing else. */
    fun feedbackBody(version: String, build: Int, android: String): String = "\n\n\u2014\nBiteCurve $version ($build)\nAndroid $android"

    /** The app's page in the Play Store, in the browser where there is no store app. */
    fun rate(context: Context) {
        val id = context.packageName
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$id")).setPackage("com.android.vending")) }
            .onFailure { open(context, "https://play.google.com/store/apps/details?id=$id") }
    }

    /** A mail the user sends from their own mail app. */
    fun sendFeedback(context: Context) {
        val body = feedbackBody(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, Build.VERSION.RELEASE)
        val uri = Uri.parse("mailto:$feedbackAddress?subject=${Uri.encode(feedbackSubject)}&body=${Uri.encode(body)}")
        // The extras too: some mail apps read only those.
        val mail = Intent(Intent.ACTION_SENDTO, uri).putExtra(Intent.EXTRA_SUBJECT, feedbackSubject).putExtra(Intent.EXTRA_TEXT, body)
        // No mail app: at least the address to write to.
        runCatching { context.startActivity(mail) }.onFailure { Toast.makeText(context, feedbackAddress, Toast.LENGTH_LONG).show() }
    }
}
