package fr.vintedassistant.mobile

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Un widget n'accepte qu'une liste fermée de vues (RemoteViews) : une seule vue hors liste, par exemple un simple
 * <View> comme filet, et l'écran d'accueil affiche « Impossible de charger le widget » (constaté en 1.69.0).
 */
class WidgetLayoutsTest {
    private val allowed = setOf(
        "FrameLayout", "LinearLayout", "RelativeLayout", "GridLayout", "AnalogClock", "Button", "Chronometer",
        "ImageButton", "ImageView", "ProgressBar", "TextView", "ViewFlipper", "ListView", "GridView", "StackView",
        "AdapterViewFlipper", "ViewStub", "CheckBox", "RadioButton", "RadioGroup", "Switch", "TextClock",
    )

    @Test fun widgetLayoutsUseOnlyRemoteViewsClasses() {
        val dir = listOf(File("src/main/res/layout"), File("app/src/main/res/layout")).first { it.isDirectory }
        val files = dir.listFiles { f -> f.name.startsWith("widget_") }!!.toList()
        assertTrue(files.isNotEmpty())
        val bad = files.flatMap { f ->
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
            val all = doc.getElementsByTagName("*")
            (0 until all.length).map { all.item(it).nodeName }.filter { it !in allowed }.map { "${f.name}: $it" }
        }
        assertTrue("Vues interdites dans un widget : $bad", bad.isEmpty())
    }
}
