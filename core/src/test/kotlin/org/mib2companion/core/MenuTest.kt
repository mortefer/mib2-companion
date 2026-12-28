package org.mib2companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The rules by which a build's green menu becomes rows; no feature is known by name. */
class MenuTest {
    private val sh = HashMap<String, String>()
    private val labels = ArrayList<Pair<String, String>>()
    private fun entry(script: String, label: String, vararg lines: String) { sh[script] = lines.joinToString("\n"); labels += script to label }
    private fun set(what: String, whenever: String = "now") = "sh \"\$PKG/scripts/menu_switch.sh\" $what $whenever \"x\""
    private fun page(values: String = ""): List<Item> {
        val esd = "screen ClusterMapNewThing ClusterMap\n\n" + labels.withIndex().joinToString("\n\n") { (i, e) -> "script\n    value   sys 1 0x0100 \"/fs/sda0/ClusterMap/GEM/${e.first}.sh\"\n    label   \"${i + 1}. ${e.second}\"" }
        return Menu.parse(esd, sh, values).single().also { assertEquals("New thing", it.title) }.items
    }

    @Test fun onAndOffAreOneSwitch() {
        entry("a_on", "Thing ON (reconnect phone)", set("CLUSTERMAP_THING 1", "phone")); entry("a_off", "Thing OFF", set("CLUSTERMAP_THING 0"))
        val p = page().single() as Item.Pick
        assertEquals("Thing", p.title)
        assertTrue(p.isOn(mapOf("CLUSTERMAP_THING" to "1")) && !p.isOn(mapOf("CLUSTERMAP_THING" to "0")) && !p.isOn(emptyMap()))
    }

    /** As the speed badge: both ON entries write a type, one through the other's script, and OFF only the main setting. */
    @Test fun aSwitchWithTypes() {
        entry("b_on", "Badge ON, type 1: text", "STYLE=\${1:-1}", set("CLUSTERMAP_BADGE 1"), set("CLUSTERMAP_BADGE_STYLE \"\$STYLE\""), set("GAL_DIRECT 0", "phone"))
        entry("b_two", "Badge ON, type 2: circle", "sh \"\$PKG/GEM/b_on.sh\" 2")
        entry("b_off", "Badge OFF", set("CLUSTERMAP_BADGE 0"))
        val p = page().single() as Item.Pick
        assertEquals(listOf("Type 1: text", "Type 2: circle"), p.names)
        assertEquals("b_two", p.chosen(mapOf("CLUSTERMAP_BADGE" to "1", "CLUSTERMAP_BADGE_STYLE" to "2"))?.script)
        assertEquals(null, p.chosen(emptyMap()))
    }

    /** Many cars have only the main setting in their file: the scripts say what counts for the rest. */
    @Test fun defaultsComeFromTheScripts() {
        entry("s", "x", "echo \"A: `setting X_A 1` B: `setting X_B any`\"", "OLD=`setting X_NONE`"); entry("t", "y", "echo `setting X_C 0`")
        entry("u", "z", "echo `setting X_C 1`"); entry("v", "w", "KEY=X_SPEED", "    *) v=115 ;;")
        assertEquals(mapOf("X_A" to "1", "X_B" to "any", "X_SPEED" to "115"), Menu.defaults(sh))
    }

    @Test fun valuesWithoutOffAreAChoiceAndAllOnIsAButton() {
        entry("all", "All ON", set("X_A 1"), set("X_B 1"))
        entry("a1", "A ON", set("X_A 1")); entry("a0", "A OFF", set("X_A 0")); entry("b1", "B ON", set("X_B 1")); entry("b0", "B OFF", set("X_B 0"))
        entry("d0", "Drag: hold", "carplay_switch X_DRAG 0 \"x\""); entry("d1", "Drag: tap", "carplay_switch X_DRAG 1 \"x\"")
        val i = page()
        assertEquals("All ON", (i[0] as Item.Act).entry.label)
        assertEquals(listOf("A", "B", "Drag"), i.drop(1).map { (it as Item.Pick).title })
        assertTrue((i[3] as Item.Pick).let { it.off == null && it.names == listOf("Hold", "Tap") })
    }

    /** What needs the knob in the car: the places become one row, a number becomes a wheel with the values the build takes. */
    @Test fun knobEntries() {
        sh["speed_place"] = "if [ \"\${1:-}\" = new ]; then\n    NAME_IS=\"New\"\n    KEY=X_NEW\n    WHERE=/tmp/x-new.where\nelse\n    NAME_IS=\"Badge\"\n    KEY=X_BADGE\n    WHERE=/tmp/x-badge.where\nfi"
        sh["speed"] = "KEY=X_SPEED\nsh \"\$PKG/scripts/menu_switch.sh\" \$KEY \$v now \"x\""
        entry("p1", "Move", "sh \"\$PKG/GEM/speed_place.sh\" new h"); entry("p2", "Size", "sh \"\$PKG/GEM/speed_place.sh\" new s"); entry("p3", "Move the badge", "sh \"\$PKG/GEM/speed_place.sh\" h")
        entry("s1", "Speed: turn the knob", "sh \"\$PKG/GEM/speed.sh\" knob"); entry("s2", "Speed back to normal", "sh \"\$PKG/GEM/speed.sh\" normal")
        val i = page("    X_NEW_SIZE=0|X_NEW_SIZE=[4-9][0-9]|X_NEW_SIZE=160) ;;\n    X_BADGE_SIZE=[3-9][0-9]) ;;\n    X_SPEED=[4-9][05]|X_SPEED=1[0-9][05]|X_SPEED=200) ;;")
        assertEquals(listOf("X_NEW" to 40..160, "X_BADGE" to 30..99), i.filterIsInstance<Item.Place>().map { it.tile.key to it.tile.sizes })
        assertEquals("/tmp/x-new.place", (i[0] as Item.Place).tile.path("place"))
        (i[2] as Item.Dial).let { assertTrue(it.title == "Speed" && it.values.first() == 40 && it.values.last() == 200 && it.values.size == 33) }
        assertEquals("Speed back to normal", (i[3] as Item.Act).entry.label)
    }

    /** ClusterMap's main: one thing with a place, and its script names the setting itself. */
    @Test fun onlyTheBadgeHasAPlace() {
        sh["speed_place"] = "WHERE=/tmp/x-badge.where\ncurrent()\n{\n    GL=`setting X_BADGE_LEFT`\n}"
        entry("p1", "Move", "sh \"\$PKG/GEM/speed_place.sh\" h"); entry("p2", "Size", "sh \"\$PKG/GEM/speed_place.sh\" s")
        val t = (page("    X_BADGE_SIZE=[3-9][0-9]) ;;").single() as Item.Place).tile
        assertEquals(listOf("X_BADGE", "/tmp/x-badge.place", 30..99), listOf(t.key, t.path("place"), t.sizes))
    }

    @Test fun whatTheAppDoesItselfIsLeftOut() {
        for (s in listOf("install", "uninstall", "status", "savelogs", "collect_for_porting", "reboot", "switch_to_turn_by_turn")) entry(s, s, "echo")
        assertTrue(runCatching { page() }.isFailure)
    }
}
