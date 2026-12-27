package dev.phosphor.launcher

import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal object ConsoleConversions {
    private val math = MathContext.DECIMAL128
    private data class Measure(val dimension: String, val label: String, val scale: BigDecimal)
    private val measures = buildMap<String, Measure> {
        fun unit(dimension: String, label: String, scale: String, names: String) {
            val measure = Measure(dimension, label, BigDecimal(scale))
            put(label.lowercase(), measure)
            for (name in names.split(' ')) put(name, measure)
        }
        unit("length", "mm", "0.001", "мм millimeters")
        unit("length", "cm", "0.01", "см centimeters")
        unit("length", "m", "1", "м meter meters метр метры метров")
        unit("length", "km", "1000", "км kilometer kilometers километр километры километров")
        unit("length", "mi", "1609.344", "mile miles миля мили миль")
        unit("length", "ft", "0.3048", "foot feet фут футы футов")
        unit("length", "in", "0.0254", "inch inches дюйм дюймы дюймов")
        unit("mass", "g", "1", "г gram grams грамм граммов")
        unit("mass", "kg", "1000", "кг kilogram kilograms килограмм килограммов")
        unit("mass", "lb", "453.59237", "lbs pound pounds фунт фунты фунтов")
        unit("mass", "oz", "28.349523125", "ounce ounces унция унции унций")
        unit("time", "ms", "0.001", "мс millisecond milliseconds миллисекунды")
        unit("time", "s", "1", "с sec secs second seconds сек секунда секунды секунд")
        unit("time", "min", "60", "мин mins minute minutes минута минуты минут")
        unit("time", "h", "3600", "ч hr hrs hour hours час часа часов часы")
        unit("time", "d", "86400", "д day days день дня дней дни сутки")
        unit("volume", "ml", "0.001", "мл milliliters")
        unit("volume", "l", "1", "л liter liters литр литры литров")
        unit("temperature", "°C", "1", "c °с celsius цельсий")
        unit("temperature", "°F", "1", "f ф °ф fahrenheit фаренгейт")
        unit("temperature", "K", "1", "к kelvin кельвин")
    }
    private val quantity = Regex("([+-]?(?:[0-9]+(?:[.,][0-9]+)?|[.,][0-9]+))\\s*([\\p{L}°$€₽]+)\\s+(?:(?:to|in|в|->|→)\\s+)?([\\p{L}°$€₽]+)")
    private val iso = Regex("[a-z]{3}")
    private fun currency(name: String): String? = when (name) {
        "$", "доллар", "доллара", "долларов", "баксов", "доллары", "долл" -> "USD"
        "₽", "р", "руб", "рубль", "рублей", "рубли", "рубля", "рублях", "rur" -> "RUB"
        "€", "евро" -> "EUR"
        "юань", "юаней", "юани" -> "CNY"
        else -> if (iso.matches(name) && name !in measures) name.uppercase() else null
    }

    data class Conversion(val amount: BigDecimal, val from: String, val to: String, val result: BigDecimal?)

    /** null result means a currency pair, to be resolved only against a dated local table. */
    fun parse(text: String): Conversion? {
        val match = quantity.matchEntire(text.trim().lowercase().replace('−', '-')) ?: return null
        val (number, source, target) = match.destructured
        val amount = number.replace(',', '.').toBigDecimal()
        val a = measures[source]
        val b = measures[target]
        if (a == null || b == null) {
            return Conversion(amount, currency(source) ?: return null, currency(target) ?: return null, null)
        }
        if (a.dimension != b.dimension) return null
        val result = if (a.dimension == "temperature") {
            val c = when (a.label) {
                "°F" -> (amount - BigDecimal(32)).multiply(BigDecimal(5)).divide(BigDecimal(9), math)
                "K" -> amount - BigDecimal("273.15")
                else -> amount
            }
            when (b.label) {
                "°F" -> c * BigDecimal("1.8") + BigDecimal(32)
                "K" -> c + BigDecimal("273.15")
                else -> c
            }
        } else (amount * a.scale).divide(b.scale, math)
        return Conversion(amount, a.label, b.label, result)
    }

    class Rates(val date: LocalDate, private val rubles: Map<String, BigDecimal>) {
        fun convert(value: Conversion): BigDecimal? {
            val from = rubles[value.from] ?: return null
            val to = rubles[value.to] ?: return null
            return (value.amount * from).divide(to, math)
        }
        fun summary(): String = listOf("USD", "EUR", "CNY").mapNotNull { code ->
            rubles[code]?.let { "$code ${it.stripTrailingZeros().toPlainString()} ₽" }
        }.joinToString(" · ")
    }

    fun rates(body: String): Rates? = try {
        val data = JSONObject(body)
        val date = OffsetDateTime.parse(data.getString("Date")).toLocalDate()
        val table = data.getJSONObject("Valute")
        val rates = mutableMapOf("RUB" to BigDecimal.ONE)
        for (code in table.keys()) {
            val row = table.getJSONObject(code)
            val value = row.get("Value").toString().toBigDecimal()
            val nominal = row.getInt("Nominal")
            if (value.signum() > 0 && nominal > 0 && code != "RUB") {
                rates[code] = value.divide(BigDecimal(nominal), math)
            }
        }
        if ("USD" in rates && "EUR" in rates) Rates(date, rates) else null
    } catch (_: JSONException) { null }
      catch (_: NumberFormatException) { null }
      catch (_: DateTimeException) { null }

    private val clock = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm VV")
    private val timeSpec = Regex("([0-9]{1,2}):([0-9]{2})(?:\\s+(.+))?")
    private val direction = Regex("\\s+(?:to|in|в|->|→)\\s+")
    private fun zone(name: String): ZoneId = ZoneId.of(when (name.lowercase()) {
        "moscow", "москва", "мск", "msk" -> "Europe/Moscow"
        "samara", "самара" -> "Europe/Samara"
        "tokyo", "токио" -> "Asia/Tokyo"
        "london", "лондон" -> "Europe/London"
        "new york", "нью-йорк", "nyc" -> "America/New_York"
        "berlin", "берлин" -> "Europe/Berlin"
        "paris", "париж" -> "Europe/Paris"
        "dubai", "дубай" -> "Asia/Dubai"
        "local", "местное" -> ZoneId.systemDefault().id
        else -> if (name.startsWith("UTC", true) || name.startsWith("GMT", true)) name.uppercase() else name
    })

    fun time(text: String, now: Instant = Instant.now()): String? {
        val spec = timeSpec.matchEntire(text)
        val places = spec?.groupValues?.get(3) ?: text
        val pair = direction.split(places, limit = 2)
        return try {
            val source = if (pair.size == 2) zone(pair.first()) else ZoneId.systemDefault()
            val target = if (places.isEmpty()) source else zone(pair.last())
            val local = now.atZone(source)
            val from = if (spec == null) local else {
                val time = LocalTime.of(spec.groupValues[1].toInt(), spec.groupValues[2].toInt())
                val wall = local.toLocalDate().atTime(time)
                // A missing or ambiguous clock reading at a DST transition has no unique conversion.
                val offset = source.rules.getValidOffsets(wall).singleOrNull() ?: return null
                ZonedDateTime.ofStrict(wall, offset, source)
            }
            if (source == target) clock.format(from)
            else "${clock.format(from)} → ${clock.format(from.withZoneSameInstant(target))}"
        } catch (_: DateTimeException) { null }
    }
}
