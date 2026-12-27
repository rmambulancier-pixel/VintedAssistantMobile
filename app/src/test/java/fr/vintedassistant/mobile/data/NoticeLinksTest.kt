package fr.vintedassistant.mobile.data

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.vintedassistant.mobile.notifications.NoticeLinks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35, 36], application = android.app.Application::class)
class NoticeLinksTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After fun clear() = NoticeLinks.clear()

    private fun link(n: Int) = PendingIntent.getActivity(context, n, Intent(context, Activity::class.java).setAction("a$n").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    @Test fun `ouvre la notification d'origine, sinon renvoie faux`() {
        NoticeLinks.remember("k1", "Vinted", 10, link(1))
        assertTrue(NoticeLinks.open(context, "Vinted", 10))
        assertEquals("a1", shadowOf(context as android.app.Application).nextStartedActivity.action)
        assertFalse("autre favori", NoticeLinks.open(context, "Vinted", 11))
        NoticeLinks.clear() // redémarrage
        assertFalse(NoticeLinks.open(context, "Vinted", 10))
    }

    @Test fun `destination perimee, repli puis oubli`() {
        val l = link(2)
        NoticeLinks.remember("k1", "Vinted", 10, l)
        l.cancel()
        assertFalse(NoticeLinks.open(context, "Vinted", 10))
        assertFalse(NoticeLinks.has("Vinted", 10))
    }

    @Test fun `deux favoris au meme instant, aucune conversation devinee`() {
        NoticeLinks.remember("k1", "Vinted", 10, link(1)); NoticeLinks.remember("k2", "Vinted", 10, link(2)); NoticeLinks.remember("k2", "Vinted", 10, link(2))
        assertFalse(NoticeLinks.has("Vinted", 10))
        NoticeLinks.remember("k1", "Vinted", 20, link(1)); NoticeLinks.remember("k1", "Vinted", 20, link(1))
        assertTrue(NoticeLinks.has("Vinted", 20))
    }
}
