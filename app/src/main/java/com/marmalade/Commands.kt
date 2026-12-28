package com.marmalade

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.math.MathContext

class Command(val name: String, val arg: String)
class App(val label: String, val component: ComponentName, val info: ResolveInfo)
class Tip(
    val label: String, val detail: String, val line: String,
    val back: Int = 0, val app: App? = null, val askContacts: Boolean = false
)

private val MAINS = listOf(
    "website" to "Open a site or search", "app" to "Open an app", "call" to "Dial a number",
    "map" to "Find a place", "note" to "Open or add a note", "calc" to "Do some math",
    "Tange" to "Tange's Note, or bring him out"
)
private val RUN = Regex("^run/\\s*(\\S*)(?:\\s+(.*))?$", RegexOption.IGNORE_CASE)
private val SEARCH = Regex("^search/\\s*[\"“”](.*)[\"“”]$", RegexOption.IGNORE_CASE)
private val WHATSAPP = Regex("^whatsapp/\\s*(.*)$", RegexOption.IGNORE_CASE)
private val SITE = Regex("^\\S+\\.\\S{2,}$")
private val PHONE = Regex("^[+\\d*#][\\d ()\\-.*#+]{2,}$")

// Returns a command only when the line is complete enough to run
fun parseCommand(line: String): Command? {
    val m = RUN.find(line) ?: return null
    val name = m.groupValues[1].lowercase()
    val arg = m.groupValues[2].trim()
    if (name == "tange") return if (arg.isEmpty()) Command(name, "") else null
    if (arg.isEmpty()) return null
    val ready = when (name) {
        "website" -> SEARCH.find(arg)?.groupValues?.get(1)?.isNotBlank() ?: SITE.matches(arg)
        "app", "map" -> true
        "call" -> PHONE.matches(WHATSAPP.find(arg)?.groupValues?.get(1) ?: arg)
        "note" -> if (arg.startsWith("add/", true)) arg.drop(4).isNotBlank() else !arg.equals("add", true)
        "calc" -> calculate(arg) != null
        else -> false
    }
    return if (ready) Command(name, arg) else null
}

private class Sum(private val s: String) {
    private var i = 0

    private fun eat(c: Char): Boolean {
        if (i < s.length && s[i] == c) { i++; return true }
        return false
    }

    fun all(): Double {
        val v = add()
        require(i == s.length)
        return v
    }

    private fun add(): Double {
        var v = multiply()
        while (true) {
            v = if (eat('+')) v + multiply() else if (eat('-')) v - multiply() else return v
        }
    }

    private fun multiply(): Double {
        var v = sign()
        while (true) {
            if (eat('*')) v *= sign()
            else if (eat('/')) {
                val by = sign()
                if (by == 0.0) throw ArithmeticException()
                v /= by
            } else return v
        }
    }

    private fun sign(): Double = if (eat('-')) -sign() else power()

    private fun power(): Double {
        var v = value()
        while (eat('%')) v /= 100
        return if (eat('^')) Math.pow(v, sign()) else v
    }

    private fun value(): Double {
        if (eat('(')) {
            val v = add()
            require(eat(')'))
            return v
        }
        val from = i
        while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
        return s.substring(from, i).toDouble()
    }
}

fun calculate(input: String): String? {
    if (input.isBlank() || input.length > 200) return null
    val s = input.lowercase().replace("of", "*").replace('x', '*').replace('×', '*')
        .replace('÷', '/').replace('−', '-').replace(",", "").filterNot { it.isWhitespace() }
    return try {
        val v = Sum(s).all()
        when {
            v.isNaN() -> "not a real number"
            v.isInfinite() -> "too big"
            else -> BigDecimal(v).round(MathContext(12)).stripTrailingZeros().toPlainString()
        }
    } catch (e: ArithmeticException) {
        "can't divide by zero"
    } catch (e: IllegalArgumentException) {
        null
    }
}

fun installedApps(context: Context): List<App> {
    val pm = context.packageManager
    val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(main, 0).map {
        App(it.loadLabel(pm).toString(), ComponentName(it.activityInfo.packageName, it.activityInfo.name), it)
    }.sortedBy { it.label.lowercase() }
}

fun contacts(context: Context): List<Pair<String, String>> = runCatching {
    val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
    val columns = arrayOf(
        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        ContactsContract.CommonDataKinds.Phone.NUMBER
    )
    context.contentResolver.query(phone, columns, null, null, "${columns[0]} ASC")!!.use { c ->
        buildList {
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val number = (c.getString(1) ?: continue).filter { it.isDigit() || it in "+*#" }
                add(name to number)
            }
        }.distinct()
    }
}.getOrDefault(emptyList())

// Suggestions for the line the cursor is on
fun tips(
    line: String, apps: () -> List<App>, people: List<Pair<String, String>>?, titles: () -> List<String>
): List<Tip> {
    val m = RUN.find(line) ?: return emptyList()
    val name = m.groupValues[1].lowercase()
    if (m.groups[2] == null) {
        return MAINS.filter { it.first.startsWith(name, true) }.map {
            Tip(it.first, it.second, if (it.first == "Tange") "run/ Tange" else "run/ ${it.first} ")
        }.filter { it.line != line }
    }
    val arg = m.groupValues[2].trimStart()
    val found: List<Tip> = when (name) {
        "website" ->
            if ("search/".startsWith(arg.lowercase()))
                listOf(Tip("search/", "Search the web", "run/ website search/ \"\"", 1))
            else emptyList()
        "app" -> apps().filter { it.label.contains(arg, true) }
            .sortedBy { !it.label.startsWith(arg, true) }
            .map { Tip(it.label, "", "run/ app ${it.label}", app = it) }
        "call" -> {
            val whatsapp = arg.startsWith("whatsapp/", true)
            val find = if (whatsapp) arg.drop(9).trim() else arg
            val start = if (whatsapp) "run/ call whatsapp/ " else "run/ call "
            val sub = if (!whatsapp && "whatsapp/".startsWith(arg.lowercase()))
                listOf(Tip("whatsapp/", "Voice call on WhatsApp", "run/ call whatsapp/ ")) else emptyList()
            val found = if (people == null) {
                if (find.any { it.isDigit() }) emptyList()
                else listOf(Tip("Allow contacts", "Tap to search by name", "", askContacts = true))
            } else people.filter { it.first.contains(find, true) }
                .map { Tip(it.first, it.second, start + it.second) }
            sub + found
        }
        "note" -> {
            val add = if ("add/".startsWith(arg.lowercase()))
                listOf(Tip("add/", "Make a new note", "run/ note add/ ")) else emptyList()
            val old = if (arg.startsWith("add/", true)) emptyList()
            else titles().filter { it.contains(arg, true) }.map { Tip(it, "Note", "run/ note $it") }
            add + old
        }
        else -> emptyList()
    }
    return found.filter { it.line != line }.take(40)
}

private fun address(arg: String): String {
    val search = SEARCH.find(arg)
    return when {
        search != null -> "https://www.google.com/search?q=" + Uri.encode(search.groupValues[1])
        arg.startsWith("https://", true) || arg.startsWith("http://", true) -> arg
        else -> "https://$arg"
    }
}

fun describe(c: Command) = when (c.name) {
    "website" -> "Open ${address(c.arg)}"
    "app" -> "Open the app \"${c.arg}\""
    "call" -> WHATSAPP.find(c.arg)?.let { "Call ${it.groupValues[1]} on WhatsApp" } ?: "Dial ${c.arg}"
    else -> "Search the map for \"${c.arg}\""
}

// WhatsApp and WhatsApp Business, with the contact entry type each uses for voice calls
private val WHATSAPPS = listOf(
    "com.whatsapp" to "vnd.android.cursor.item/vnd.com.whatsapp.voip.call",
    "com.whatsapp.w4b" to "vnd.android.cursor.item/vnd.com.whatsapp.w4b.voip.call"
)

private class Entry(val name: String, val id: Long, val digits: String, val app: String, val type: String)

// Contact name and WhatsApp call entry for a number, if the phone has them
private fun whatsappEntry(context: Context, number: String): Entry? = runCatching {
    val resolver = context.contentResolver
    val tail = number.filter { it.isDigit() }.trimStart('0').takeLast(8)
    val lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
    val people = resolver.query(
        lookup,
        arrayOf(ContactsContract.PhoneLookup._ID, ContactsContract.PhoneLookup.DISPLAY_NAME),
        null, null, null
    )!!.use { c ->
        buildList { while (c.moveToNext()) add(c.getLong(0) to (c.getString(1) ?: number)) }
    }
    people.firstNotNullOfOrNull { (contact, name) ->
        resolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID, ContactsContract.Data.DATA1, ContactsContract.Data.MIMETYPE),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} IN (?, ?)",
            arrayOf("$contact", WHATSAPPS[0].second, WHATSAPPS[1].second), null
        )!!.use { c ->
            var found: Entry? = null
            while (found == null && c.moveToNext()) {
                val digits = (c.getString(1) ?: "").substringBefore('@').filter { it.isDigit() }
                val app = WHATSAPPS.firstOrNull { it.second == c.getString(2) }
                if (app != null && digits.endsWith(tail)) {
                    found = Entry(name, c.getLong(0), digits, app.first, app.second)
                }
            }
            found
        }
    }
}.getOrNull()

// Returns null if it opened, otherwise the name of the error
private fun tryStart(context: Context, intent: Intent): String? =
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .exceptionOrNull()?.javaClass?.simpleName

private fun openChat(context: Context, digits: String) {
    val link = Uri.parse("https://wa.me/$digits")
    val apps: List<String?> = WHATSAPPS.map { it.first } + listOf(null)
    val opened = apps.any { tryStart(context, Intent(Intent.ACTION_VIEW, link).setPackage(it)) == null }
    if (!opened) Toast.makeText(context, "Couldn't open WhatsApp", Toast.LENGTH_SHORT).show()
}

private fun whatsapp(context: Context, number: String) {
    val entry = whatsappEntry(context, number)
    if (entry == null && number.startsWith("0")) {
        Toast.makeText(context, "Add + and the country code to this number", Toast.LENGTH_LONG).show()
        return
    }
    AlertDialog.Builder(context)
        .setTitle(if (entry != null) "Call ${entry.name} on WhatsApp?" else "Open WhatsApp chat?")
        .setMessage(if (entry != null) number else "Direct calling isn't available for $number. Tap call in the chat.")
        .setPositiveButton(if (entry != null) "Call" else "Open") { _, _ ->
            if (entry == null) openChat(context, number.filter { it.isDigit() })
            else {
                val call = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse("content://com.android.contacts/data/${entry.id}"), entry.type)
                    .setPackage(entry.app)
                val error = tryStart(context, call)
                if (error != null) {
                    Toast.makeText(context, "Direct call failed: $error. Opening chat.", Toast.LENGTH_LONG).show()
                    openChat(context, entry.digits)
                }
            }
        }
        .setNegativeButton("Cancel", null)
        .show()
}

fun launchCommand(context: Context, c: Command) {
    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    if (c.name == "tange") return
    if (c.name == "call") WHATSAPP.find(c.arg)?.let { return whatsapp(context, it.groupValues[1].trim()) }
    val intent = when (c.name) {
        "website" -> Intent(Intent.ACTION_VIEW, Uri.parse(address(c.arg)))
        "call" -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", c.arg, null))
        "map" -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(c.arg)))
        else -> {
            val all = installedApps(context)
            val app = all.firstOrNull { it.label.equals(c.arg, true) }
                ?: all.firstOrNull { it.label.startsWith(c.arg, true) }
                ?: return toast("App not installed")
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)
        }
    }
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { toast("Nothing on this phone can open that") }
}

@Composable
private fun AppIcon(app: App) {
    val context = LocalContext.current
    val picture = remember(app.component) {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val icon = app.info.loadIcon(context.packageManager)
        icon.setBounds(0, 0, 96, 96)
        icon.draw(Canvas(bitmap))
        bitmap.asImageBitmap()
    }
    Image(picture, null, Modifier.padding(end = 12.dp).size(32.dp))
}

@Composable
fun CommandPanel(list: List<Tip>, pick: (Tip) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 176.dp)) {
            items(list) { tip ->
                Row(
                    Modifier.fillMaxWidth().clickable { pick(tip) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tip.app?.let { AppIcon(it) }
                    Column {
                        Text(tip.label, style = MaterialTheme.typography.bodyLarge)
                        if (tip.detail.isNotEmpty()) Text(tip.detail, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
