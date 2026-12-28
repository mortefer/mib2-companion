package org.mib2companion.core

/** One entry of the build's green menu. [sets]: the settings its script writes, as far as they can be read from it. */
class Entry internal constructor(val script: String, val label: String, internal val sets: Map<String, Set>) {
    internal class Set(val value: String, val now: Boolean)
}

/** Something drawn over the cockpit map that GEM/speed_place.sh can place. [sizes]: the heights the build takes. */
class Tile internal constructor(val name: String, val key: String, private val files: String, val sizes: IntRange) {
    internal fun path(what: String) = files + what

    /** [box] made [height] high about its middle, within the limits and the window, its shape kept. */
    fun sized(box: Box, height: Int): Box {
        val most = minOf(sizes.last, box.winH * (if (key == CAR_DATA) 2 else 1) / 3, box.winW * box.h / box.w)
        val h = height.coerceIn(minOf(sizes.first, most), most)
        val w = (h * box.w + box.h / 2) / box.h
        return box.copy(w = w, h = h).at(box.x + (box.w - w) / 2, box.y + (box.h - h) / 2)
    }

    companion object { const val CAR_DATA = "CLUSTERMAP_CAR_DATA" }
}

/** A row of a [Page]. */
sealed interface Item {
    /** One of several values of [key]; with an [off] entry it is a switch, and [on] what it can be switched on as. */
    class Pick(val title: String?, val key: String, val off: Entry?, val on: List<Entry>, val names: List<String>) : Item {
        fun isOn(conf: Map<String, String>) = on.any { it.sets.getValue(key).value == conf[key] }

        /** The one that is set, told apart by the settings in which they differ. */
        fun chosen(conf: Map<String, String>): Entry? {
            val apart = on.flatMap { it.sets.keys }.distinct().filter { k -> k == key || on.mapNotNull { it.sets[k]?.value }.distinct().size > 1 }
            return on.firstOrNull { e -> apart.all { k -> e.sets[k].let { it == null || it.value == conf[k] } } }
        }
    }

    /** A number that is turned with the knob in the car. */
    class Dial(val title: String, val key: String, val values: List<Int>) : Item

    /** Place and size of [tile]. */
    class Place(val tile: Tile) : Item

    /** Anything else: its script runs, and what it says is shown. */
    class Act(val entry: Entry) : Item
}

class Page(val name: String, val title: String, val about: String?, val notes: List<String>, val items: List<Item>)

/**
 * The build's own green menu, as the app shows it. Nothing here knows a
 * feature: what a build adds to its menu is in the app too. The rules:
 * entries that write the same setting belong together, one that says OFF makes
 * them a switch, and what needs the MMI knob gets a wheel on the phone.
 */
object Menu {
    /** The app does these itself, they need the card, or they take the map out of the car. */
    private val hidden = Regex("install|uninstall|reboot|status|savelogs|collect_.*|switch_to_turn_by_turn")
    private val setting = Regex("""(?:menu_switch\.sh"|\b[a-z]+_switch)\s+([A-Z][A-Z0-9_]+)\s+("?\$?\w+"?)(?:\s+(\w+))?""")
    private val call = Regex("""GEM/([a-z0-9_]+)\.sh"[ \t]*([a-z0-9 ]*)""")
    private val given = Regex("""\b([A-Z]+)=\$\{1:-(\w+)\}""")
    private val placeKey = Regex("""`setting ([A-Z][A-Z0-9_]+)_LEFT`""")
    private val ownKey = Regex("""(?m)^\s*KEY=([A-Z][A-Z0-9_]+)\s*$""")
    private val default = Regex("""\bsetting\s+([A-Z][A-Z0-9_]+)\s+"?([a-z0-9-]+)"?""")
    private val number = Regex("""\*\)\s*v=(\d+)""")
    private val off = Regex("""\bOFF\b""")
    private val on = Regex("""\bON\b""")

    /** [esd]: the menu file; [scripts]: the telling lines of each GEM script; [switch]: menu_switch.sh, which knows the values. */
    fun parse(esd: String, scripts: Map<String, String>, switch: String): List<Page> {
        val tiles = tiles(scripts["speed_place"].orEmpty(), switch)
        val about = Regex("""(?m)^#\s+(ClusterMap\w+)\s{2,}(\S.*)$""").findAll(esd).associate { it.groupValues[1] to it.groupValues[2].trim() }
        return esd.split(Regex("""(?m)^(?=screen\s)""")).drop(1).mapNotNull { part ->
            val name = Regex("""screen\s+(\w+)""").find(part)?.groupValues?.get(1) ?: return@mapNotNull null
            val notes = Regex("""(?m)^keyValue\s*\n[^\n]*\n\s*label\s+"(.*)"""").findAll(part).map { it.groupValues[1] }.filter { it.isNotBlank() }.toList()
            val entries = Regex("""(?m)^script\s*\n[^\n]*/GEM/([a-z0-9_]+)\.sh"\s*\n\s*label\s+"(.*)"""").findAll(part)
                .map { it.groupValues[1] to it.groupValues[2].replace(Regex("""^\d+\.\s*"""), "").trim() }
                .filter { (s, _) -> !hidden.matches(s) && s in scripts }
                .map { (s, l) -> Entry(s, l, sets(s, scripts)) }.toList()
            items(entries, scripts, tiles, switch).takeIf { it.isNotEmpty() }?.let { Page(name, title(name), about[name], notes, it) }
        }
    }

    /** What counts while a setting is not in the car's file, as far as the scripts say it; not where two of them differ. */
    internal fun defaults(scripts: Map<String, String>): Map<String, String> {
        val said = scripts.values.flatMap { t -> default.findAll(t).map { it.groupValues[1] to it.groupValues[2] } } +
            scripts.values.mapNotNull { t -> ownKey.find(t)?.let { k -> number.find(t)?.let { k.groupValues[1] to it.groupValues[1] } } }
        return said.groupBy({ it.first }, { it.second }).filterValues { it.distinct().size == 1 }.mapValues { it.value.first() }
    }

    private fun title(name: String): String = when (val n = name.removePrefix("ClusterMap")) {
        "" -> "ClusterMap"
        "AndroidAuto" -> "Android Auto"
        "CarPlay" -> "CarPlay"
        else -> n.replace(Regex("([a-z])([A-Z])")) { "${it.groupValues[1]} ${it.groupValues[2].lowercase()}" }
    }

    private fun sets(script: String, scripts: Map<String, String>, arg: String? = null): Map<String, Entry.Set> {
        val text = scripts[script] ?: return emptyMap()
        val words = given.findAll(text).associate { it.groupValues[1] to (arg ?: it.groupValues[2]) }
        val own = setting.findAll(text).mapNotNull { m ->
            val (key, raw, whenever) = m.destructured
            val v = raw.trim('"')
            (if (v.startsWith("$")) words[v.drop(1)] else v)?.let { key to Entry.Set(it, whenever == "now") }
        }.toMap()
        if (own.isNotEmpty() || arg != null || setting.containsMatchIn(text)) return own
        val c = calls(text).singleOrNull() ?: return own
        return if (c.first == "speed_place" || c.second.isEmpty()) own else sets(c.first, scripts, c.second)
    }

    private fun calls(text: String) = call.findAll(text).map { it.groupValues[1] to it.groupValues[2].trim() }.filter { it.first != "install" }.toList()

    private fun items(entries: List<Entry>, scripts: Map<String, String>, tiles: Map<String, Tile>, switch: String): List<Item> {
        // A setting with switches of its own: an entry that writes only such ones is an "all on".
        val single = entries.filter { it.sets.size == 1 }.groupBy({ it.sets.keys.first() }, { it.sets.values.first().value }).filterValues { it.distinct().size > 1 }.keys
        fun key(e: Entry): String? = e.sets.keys.filter { k -> (e.sets.size == 1 || k !in single) && entries.any { o -> o.sets[k].let { it != null && it.value != e.sets.getValue(k).value } } }
            .minWithOrNull(compareBy({ !e.sets.getValue(it).now }, { it.length }))
        val groups = entries.groupBy(::key)
        val done = HashSet<Any>()
        return entries.mapNotNull { e ->
            val k = key(e)
            val calls = calls(scripts.getValue(e.script))
            val tile = calls.singleOrNull()?.takeIf { it.first == "speed_place" && e.sets.isEmpty() }?.let { (_, a) -> tiles[a.substringBeforeLast(' ', "")] }
            val dial = calls.singleOrNull()?.takeIf { it.second == "knob" }?.let { (s, _) -> ownKey.find(scripts[s].orEmpty())?.groupValues?.get(1) }
            val group = k?.let(groups::getValue)
            when {
                tile != null -> if (done.add(tile)) Item.Place(tile) else null
                dial != null && values(dial, switch).size > 1 -> Item.Dial(e.label.substringBefore(':'), dial, values(dial, switch))
                group != null && group.size > 1 -> if (done.add(k)) pick(k, group) else null
                else -> Item.Act(e)
            }
        }
    }

    private fun pick(key: String, group: List<Entry>): Item.Pick {
        val offs = group.filter { off.containsMatchIn(it.label) }
        val none = offs.singleOrNull()
        val rest = group - setOfNotNull(none)
        fun cap(s: String) = s.replaceFirstChar { it.uppercase() }
        if (none != null) {
            val title = none.label.split(off, 2).first().trim(' ', ':')
            return Item.Pick(title, key, none, rest, rest.map { cap(it.label.removePrefix(title).trim().replaceFirst(on, "").trim(' ', ':', ',')).ifEmpty { it.label } })
        }
        val title = rest.map { it.label.substringBefore(": ", "") }.distinct().singleOrNull()?.ifEmpty { null }
        return Item.Pick(title, key, null, rest, rest.map { e -> title?.let { cap(e.label.removePrefix("$it: ")) } ?: e.label })
    }

    /** The whole numbers menu_switch.sh takes for [key]: its lines are shell patterns. */
    internal fun values(key: String, switch: String): List<Int> {
        val takes = Regex("""(?<![A-Z_])${Regex.escape(key)}=([-0-9\[\]]+)(?=[|)])""").findAll(switch).map { Regex(it.groupValues[1]) }.toList()
        return (-1..999).filter { n -> takes.any { it.matches(n.toString()) } }
    }

    /** What speed_place.sh places, by its first word; the one without a word is the speed badge. */
    private fun tiles(text: String, switch: String): Map<String, Tile> {
        val parts = Regex("""if \[ "\$\{1:-\}" = (\w+) \]; then""").findAll(text).toList()
        val blocks = if (parts.isEmpty()) mapOf("" to text) else {
            val end = Regex("""(?m)^else\s*$""").find(text, parts.last().range.last)?.range?.first ?: text.length
            parts.mapIndexed { i, p -> p.groupValues[1] to text.substring(p.range.last, parts.getOrNull(i + 1)?.range?.first ?: end) }.toMap() + ("" to text.substring(end))
        }
        return blocks.mapNotNull { (word, b) ->
            // Without a KEY of its own (ClusterMap's main, where only the badge has a place) it reads the setting by its name.
            val key = (ownKey.find(b) ?: placeKey.find(b))?.groupValues?.get(1)
            val files = Regex("""(?m)^\s*WHERE=(/tmp/[a-z0-9-]+\.)where\s*$""").find(b)?.groupValues?.get(1)
            val sizes = key?.let { k -> values(k + "_SIZE", switch).filter { it > 0 } }.orEmpty()
            if (key == null || files == null || sizes.isEmpty()) null
            else word to Tile(Regex("""NAME_IS="([^"]*)"""").find(b)?.groupValues?.get(1) ?: "Speed badge", key, files, sizes.first()..sizes.last())
        }.toMap()
    }
}
