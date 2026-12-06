package com.qalsmartkeyboard.app.passwordmanager

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.qalsmartkeyboard.data.passwordvault.CachedWebsite
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun WebsiteIcon(site: CachedWebsite) {
    var bitmap by remember(site.iconUrl) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(site.iconUrl) {
        val icon = site.iconUrl ?: return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            runCatching { URL(icon).openStream().use { input -> BitmapFactory.decodeStream(input) } }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(bitmap!!.asImageBitmap(), contentDescription = null, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
    } else {
        VaultLetterIcon(site.name)
    }
}
