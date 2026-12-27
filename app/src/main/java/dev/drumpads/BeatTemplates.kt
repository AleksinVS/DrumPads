package dev.drumpads

internal data class BeatTemplate(
    val style: String,
    val title: String,
    val bpm: Int,
    val loop: LoopSpec,
    val notes: LongArray
)

// Pad indices match Studio.names. Only the lanes used by this collection are named.
private const val KICK = 0
private const val SNARE = 1
private const val HAT = 2
private const val OPEN = 3
private const val CLAP = 4
private const val LOW = 5
private const val MID = 6
private const val HIGH = 7
private const val RIM = 8
private const val CRASH = 9
private const val RIDE = 10
private const val SHAKER = 11
private const val COWBELL = 12
private const val CLAVE = 13
private const val SNAP = 14
private const val TAMBOURINE = 15
private const val SUB = 16
private const val STICK = 17
private const val BONGO = 19
private const val CONGA = 20
private const val WOOD = 21
private const val CABASA = 22
private const val SPLASH = 24

/**
 * Each lane is one repeated bar or two bars separated by '|'. Spaces are for
 * grouping. A dot is a rest, x a strike. Positions are calculated from the
 * bar origin to keep triplets on time without accumulating rounding error.
 */
private fun beat(
    style: String,
    title: String,
    bpm: Int,
    vararg lanes: Pair<Int, String>,
    n: Int = 4,
    d: Int = 4,
    triplets: Boolean = false,
    swing: Int = 50
): BeatTemplate {
    val loop = LoopSpec(bars = 2, numerator = n, denominator = d)
    val barTicks = loop.ticks / loop.bars
    val slots = if (triplets) n * 3 else loop.stepsPerBar
    require(!triplets || (d == 4 && swing == 50))
    val notes = mutableListOf<Long>()
    for ((pad, lane) in lanes) {
        val bars = lane.replace(" ", "").split('|')
        require(bars.size in 1..loop.bars)
        repeat(loop.bars) { bar ->
            val strikes = bars[bar % bars.size]
            require(strikes.length == slots) { "$title, pad $pad, bar $bar" }
            for ((i, symbol) in strikes.withIndex()) {
                if (symbol == '.') continue
                require(symbol == 'x')
                // Swing is the first sixteenth's percentage of each eighth.
                val delay = if (i % 2 == 0) 0L else (swing - 50) * 5_000L
                val tick = bar * barTicks + (i * barTicks + slots / 2) / slots + delay
                notes += (tick shl 5) or pad.toLong()
            }
        }
    }
    return BeatTemplate(style, title, bpm, loop, notes.toLongArray().apply { sort() })
}

internal val beatTemplates: List<BeatTemplate> = listOf(
    beat("Hip-Hop", "Дворы", 89,
        KICK to "x..x .... ..x. .x.. | x... ..x. x..x ....",
        SNARE to ".... x... .... x...",
        HAT to "x.x. x.xx x.x. x... | x.x. x.x. x..x x.x.",
        OPEN to ".... .... .... ..x. | .... .... .... ....",
        RIM to ".... .... .x.. .... | .... ...x .... ...x",
        swing = 56
    ),
    beat("Hip-Hop", "Вразвалку", 81,
        KICK to "x... .x.x ..x. .... | x..x .... .xx. ..x.",
        SNARE to ".... x... .... x...",
        SHAKER to "x..x ..x. x.xx ..x.",
        HAT to "..x. .... ..x. .x.. | ..x. .x.. ..x. ....",
        CLAP to ".... .... .... x... | .... x... .... ....",
        swing = 62
    ),
    beat("Hip-Hop", "Переулок", 97,
        KICK to "x.x. .... ...x ..x. | x.x. ...x x... .x..",
        SNARE to ".... x..x .... x... | .... x... ..x. x...",
        RIDE to "x... ..x. x... ..x.",
        HAT to "..x. x... ..x. x...",
        COWBELL to ".... .... .... .... | ...x .... .... ..x."
    ),

    beat("Rap", "Полголоса", 74,
        SUB to "x... .... .x.. .... | x... ...x .... ..x.",
        SNAP to ".... x... .... x...",
        HAT to "x... ..x. ..x. ...x | x.x. .... ..x. .x..",
        RIM to ".... .... ...x .... | .... .x.. .... ...."
    ),
    beat("Rap", "На выдохе", 92,
        KICK to "x..x .... x... .xx. | x... ..x. x.x. ....",
        CLAP to ".... x... .... x...",
        RIM to ".... ..x. .... .... | ...x .... .... ..x.",
        HAT to "x.x. x... x.x. ..x. | x... x.x. x... x...",
        OPEN to ".... .... .... .... | .... .... ..x. ....",
        swing = 54
    ),
    beat("Rap", "Строка за строкой", 106,
        KICK to "x... .x.. ...x .... | ..x. .... x..x .x..",
        SNARE to ".... .... x... ....",
        CLAVE to "...x .... .... ..x. | .... .x.. .... x...",
        HAT to "x.x. ..x. x.x. x.x. | x.x. ..xx x.x. ....",
        SHAKER to ".... .... .... .... | .... .... .... xxxx"
    ),

    beat("Trap", "Подземка", 138,
        SUB to "x... ...x .... .x.. | x... ..x. ..x. ....",
        CLAP to ".... .... x... ....",
        HAT to "x.x. xxxx x.x. x... | x.xx x.x. xxx. x.xx",
        OPEN to ".... .... .... ..x. | .... .... .... ....",
        SNAP to ".... .... .... .... | .... .... .... .x.."
    ),
    beat("Trap", "Тройной след", 154,
        KICK to "x.. ..x ... .x. | x.x ... ... ..x",
        SUB to "... ... ..x ... | ... .x. ... ...",
        SNARE to "... ... x.. ...",
        HAT to "x.x x.. xxx x.x | x.. xxx x.x xxx",
        OPEN to "... ..x ... ... | ..x ... ... ...",
        triplets = true
    ),
    beat("Trap", "Срыв", 146,
        KICK to "x... .x.. .... ..x. | ...x .... ..x. .x..",
        SUB to ".... .... ..x. .... | x... .... .... ....",
        SNARE to ".... .... x... .... | .... .... x... ..xx",
        HAT to "xxxx x... x.xx xx.. | xx.. x.xx x.x. ....",
        OPEN to ".... ..x. .... .... | ..x. .... .... x...",
        RIM to "...x .... .... ...x | .... ...x .... ...."
    ),

    beat("Metal", "Стальной шаг", 151,
        KICK to "x.xx ..xx x.xx ..x. | x.xx ..xx xx.x x.x.",
        SNARE to ".... x... .... x... | .... x... .... x..x",
        RIDE to "..x. x.x. x.x. x.x. | x.x. x.x. x.x. ....",
        CRASH to "x... .... .... .... | .... .... .... ....",
        MID to ".... .... .... .... | .... .... .... .x..",
        LOW to ".... .... .... .... | .... .... .... ..x."
    ),
    beat("Metal", "Семь заклёпок", 167,
        KICK to "x.xx x.x. x.x.xx | x.x. x.xx xx..xx",
        SNARE to "..x. ..x. ...x.. | ..x. ..x. ..x..x",
        HAT to "x.x. x.x. x.x.x. | x.x. x.x. x.x...",
        CRASH to "x... .... x..... | .... .... x.....",
        LOW to ".... .... ...... | .... .... ....x.",
        n = 7, d = 8
    ),
    beat("Metal", "Горн", 133,
        KICK to "x..xx. x..x.x | xx.x.. x.x..x",
        SNARE to "...... x..... | ...... x...x.",
        RIDE to "x.x.x. x.x.x. | x.x.x. x.....",
        CRASH to "x..... ...... | ...... ......",
        HIGH to "...... ...... | ...... .x....",
        MID to "...... ...... | ...... ..x...",
        LOW to "...... ...... | ...... ...x.x",
        n = 6, d = 8
    ),

    beat("DeathMetal", "Вихрь", 205,
        KICK to "x.x. x.x. x.xx x.x. | x.x. x.x. xxxx xx..",
        SNARE to ".x.x .x.x .x.x .x.x | .x.x .x.x .x.x ..xx",
        RIDE to "x.x. x.x. x.x. x.x. | x.x. x.x. x.x. ....",
        CRASH to "x... .... .... .... | .... .... .... x..."
    ),
    beat("DeathMetal", "Две педали", 184,
        KICK to "xxxx xxxx xx.x xxxx | xxxx .xxx xxxx x...",
        SNARE to ".... x... .... x... | .... x... .... x...",
        CRASH to "x... .... x... .... | .... .... x... ....",
        HAT to "..x. x.x. ..x. x.x. | x.x. x.x. ..x. ....",
        HIGH to ".... .... .... .... | .... .... .... .x..",
        MID to ".... .... .... .... | .... .... .... ..x.",
        LOW to ".... .... .... .... | .... .... .... ...x"
    ),
    beat("DeathMetal", "Разлом", 173,
        KICK to "xxx. xxx. xx.. xxxx x.x. | xx.x xx.x xxxx .xx. xx.x",
        SNARE to "...x ...x ..x. ..x. ..x. | ..x. ..x. ...x x... .x..",
        RIDE to "x.x. x.x. x.x. x.x. x.x.",
        CRASH to "x... .... .... x... .... | .... .... x... .... ....",
        LOW to ".... .... .... .... .... | .... .... .... .... ..xx",
        n = 5
    ),

    beat("RapCore", "Под бетон", 98,
        KICK to "x..x ..x. x... ...x | x..x .x.. x.x. ....",
        SNARE to ".... x... .... x...",
        HAT to "x.x. x.x. x... x.x. | x.x. x.x. x.x. x...",
        OPEN to ".... .... ..x. .... | .... .... .... ..x.",
        CRASH to "x... .... .... .... | .... .... .... ...."
    ),
    beat("RapCore", "Короткий фитиль", 118,
        KICK to "xx.. ...x .xx. .... | xx.. .... ...x ..x.",
        SNARE to ".... x... .... x..x | .... x... .... x...",
        RIDE to "x... x... x... x...",
        SHAKER to "..x. ..x. ..x. ..x. | ..x. ..x. ..x. ....",
        LOW to ".... .... .... .... | .... ..xx .... .x.x",
        CRASH to ".... .... .... .... | x... .... .... ...."
    ),
    beat("RapCore", "Обратный отсчёт", 131,
        KICK to "x.xx .... ..x. .x.x | x..x x... .... ..xx",
        SNARE to ".... .... x... .... | .... .... x... ...x",
        OPEN to "..x. ..x. ..x. ..x. | ..x. ..x. .... ....",
        HAT to "x... x... x... x... | x... x... x.xx xx..",
        CLAP to ".... .... x... ....",
        CRASH to ".... .... .... .... | .... .... .... ..x."
    ),

    beat("Pop", "На крыше", 112,
        KICK to "x... ..x. x... ..x. | x... ..x. x..x ....",
        CLAP to ".... x... .... x...",
        HAT to "x.x. x.x. x.x. x... | x.x. x.x. x.x. x.xx",
        OPEN to ".... .... .... ..x. | .... .... .... ....",
        TAMBOURINE to ".... .... .... x... | .... x... .... x..."
    ),
    beat("Pop", "Три огня", 99,
        KICK to "x... .... ..x. | x... ..x. ....",
        RIM to ".... x... x... | .... x... x..x",
        SHAKER to "x.x. x.x. x.x.",
        SNAP to ".... .... x... | .... x... ....",
        n = 3
    ),
    beat("Pop", "Яркий день", 124,
        KICK to "x... x... x... x... | x... x... x.x. x...",
        SNARE to ".... x... .... x...",
        HAT to "..x. ..x. ..x. ..x. | ..x. ..x. ..x. ....",
        SPLASH to "x... .... .... .... | .... .... .... ....",
        SHAKER to ".x.x .x.x .x.x .x.x | .x.x .x.x .x.x ....",
        HIGH to ".... .... .... .... | .... .... .... .x..",
        LOW to ".... .... .... .... | .... .... .... ..xx"
    ),

    beat("Shuffle", "На колёсах", 115,
        KICK to "x.. ..x x.. .x. | x.x ... x.. ..x",
        SNARE to "... x.. ... x..",
        HAT to "x.x x.x x.x x.. | x.x x.x x.x x.x",
        OPEN to "... ... ... ..x | ... ... ... ...",
        RIM to "... ... .x. ... | ... ..x ... ...",
        triplets = true
    ),
    beat("Shuffle", "Подскок", 139,
        KICK to "x.x ... x.. ..x | x.. ..x x.x ...",
        SNARE to "... x.. ... x.x | ... x.. ... xx.",
        RIDE to "x.. x.x x.. x.x",
        HAT to "..x ... ..x ...",
        LOW to "... ... ... ... | ... ... ... ..x",
        triplets = true
    ),
    beat("Shuffle", "Мягкий ход", 156,
        KICK to "x...x. ...... x...x. ....x. | x..... ....x. x.x... ......",
        RIM to "...... x..... ...... x.....",
        SHAKER to "x...x. x...x. x...x. x...x.",
        COWBELL to "x..... ...... ...... ...... | ...... ...... x..... ......",
        SNARE to "...... ...... ...... ...... | ...... ...... ...... ..x.x.",
        n = 12, d = 8
    ),

    beat("Jazz", "После полуночи", 149,
        RIDE to "x.. x.x x.. x.x | x.x x.. x.. x.x",
        HAT to "... x.. ... x..",
        KICK to "x.. ... ..x ... | ... ..x ... x..",
        RIM to "..x ... ... .x. | x.. ... ..x ...",
        triplets = true
    ),
    beat("Jazz", "Вальс у окна", 126,
        RIDE to "x.. x.x x.. | x.x x.. x.x",
        KICK to "x.. ... ... | x.. ... ..x",
        HAT to "... x.. ...",
        RIM to "... ... ..x | ... .x. x..",
        MID to "... ... ... | ... ... .x.",
        n = 3, triplets = true
    ),
    beat("Jazz", "Пятый угол", 164,
        KICK to "x.. ... ... x.. ... | x.. ... ..x ... ...",
        RIDE to "x.x x.. x.x x.. x.x | x.. x.x x.. x.x x..",
        HAT to "... x.. ... ... x..",
        SNARE to "... ..x ... ... x.. | ..x ... ... x.. ..x",
        n = 5, triplets = true
    ),

    beat("Blues", "Старая пристань", 104,
        KICK to "x..... ...... x...x. ...... | x..... ....x. x..... ..x...",
        SNARE to "...... x..... ...... x.....",
        RIDE to "x.x.x. x.x.x. x.x.x. x.x.x.",
        RIM to "...... ...... ...... ....x. | ...... ...... ..x... ......",
        n = 12, d = 8
    ),
    beat("Blues", "Беглый поезд", 128,
        KICK to "x.. ... x.x ... | x.. ..x x.. ...",
        SNARE to "... x.. ... x.. | ... x.. ... x.x",
        HAT to "x.x x.x x.x x.x | x.x x.x x.. x.x",
        OPEN to "... ... ... ... | ... ... ..x ...",
        STICK to "..x ... .x. ... | ... .x. ... .x.",
        triplets = true
    ),
    beat("Blues", "Речной туман", 83,
        KICK to "x...x. ...... | x..... ..x...",
        RIM to "...... x.....",
        HAT to "x.x.x. x.x.x. | x.x.x. x.....",
        RIDE to "x..... ...... | ...... ....x.",
        LOW to "...... ...... | ...... ...x..",
        n = 6, d = 8
    ),

    beat("Club Dance", "Стробоскоп", 126,
        KICK to "x... x... x... x...",
        CLAP to ".... x... .... x...",
        OPEN to "..x. ..x. ..x. ..x.",
        HAT to "x... x... x... x... | x... x... x... x..x",
        CABASA to ".... .x.. .... .x.. | ...x .x.. ...x ...."
    ),
    beat("Club Dance", "Ночная смена", 132,
        KICK to "x... x... x... x... | x... x... x... x..x",
        SNARE to ".... x... .... x... | .... x... .... x.xx",
        HAT to "x.xx x.xx x.xx x... | x.xx x... x.xx ....",
        OPEN to ".... .... .... ..x. | .... ..x. .... ..x.",
        RIDE to ".... .... .... .... | x... x... x... ...."
    ),
    beat("Club Dance", "Тёплый ток", 117,
        KICK to "x... x... x... x... | x... x... x... ..x.",
        SNAP to ".... x... .... x...",
        HAT to "..x. ..x. ..x. ..x.",
        CONGA to "...x ..x. .... .x.. | .... .x.. ...x ....",
        BONGO to ".... .... ..x. ...x | ...x .... .... x...",
        swing = 54
    ),

    beat("Folk", "Круговой пляс", 112,
        KICK to "x..... x..... | x..... x...x.",
        TAMBOURINE to "x.x.x. x.x.x.",
        WOOD to "....x. ..x... | ..x... ..x...",
        LOW to "...... x..... | ...... ...x..",
        n = 6, d = 8
    ),
    beat("Folk", "Семь шагов", 143,
        LOW to "x... x... x..... | x... .... x...x.",
        RIM to "..x. ..x. ..x.x. | ..x. x.x. ..x...",
        SHAKER to "x.x. x.x. x.x.x.",
        MID to ".... .... ...x.. | .... .... .....x",
        n = 7, d = 8
    ),
    beat("Folk", "Хоровод", 94,
        KICK to "x... .... .... | x... .... ..x.",
        CLAP to ".... x... x... | .... x... ....",
        TAMBOURINE to "x.x. ..x. ..x. | x.x. ..x. x.x.",
        WOOD to ".... ...x .... | .... .... .x.x",
        n = 3
    ),

    beat("UK Garage", "Мокрый асфальт", 129,
        KICK to "x... ...x ..x. .... | x... ..x. ...x ..x.",
        SNARE to ".... x... .... x...",
        HAT to "..xx ..x. .x.. ..x. | ..x. .x.x ..x. .x..",
        OPEN to ".... .... ..x. .... | .... .... .... ..x.",
        RIM to ".... .... ...x .... | ...x .... x... ...x",
        swing = 58
    ),
    beat("UK Garage", "Пересадка", 133,
        KICK to "x..x .... .x.. ..x. | .... ..x. x..x ....",
        CLAP to ".... x... .... x...",
        HAT to ".x.. ..xx ..x. .x.x | .x.x ..x. .x.. ..xx",
        OPEN to "..x. .... .... .... | .... .... ..x. ....",
        SUB to ".... .... .... .... | x... .... .... .x..",
        STICK to ".... .x.. .... ...x | .... .... ...x ....",
        swing = 62
    ),
    beat("UK Garage", "Свет в тоннеле", 136,
        KICK to "x... x... x... x... | x... x... ..x. x..x",
        SNARE to ".... x... .... x...",
        HAT to "...x ..x. .x.x ..x. | .x.x .... ..xx ..x.",
        OPEN to "..x. .... ..x. .... | .... ..x. .... ....",
        SHAKER to ".x.. ...x .... .x.x | .... .x.x .... ...x",
        swing = 56
    ),

    beat("Drum & Bass", "Высота", 168,
        KICK to "x... .... ..x. .... | x... ...x ..x. ....",
        SNARE to ".... x... .... x...",
        HAT to "x.x. x.xx x.x. x.x. | x.x. xx.. x.x. x...",
        OPEN to ".... .... .... .... | .... ..x. .... ..x.",
        RIM to ".... ..x. .x.. .... | ...x .... .... .x.x"
    ),
    beat("Drum & Bass", "Рваный рейс", 174,
        KICK to "x... .x.. ..x. ...x | x.x. .... .x.. ..x.",
        SNARE to ".... x... .... x.x. | .... x..x .... x...",
        RIDE to "x.x. x.x. x.x. x.x. | x.x. x.x. x... ....",
        HAT to "...x .... .x.x .... | .x.. ..x. ..xx ....",
        HIGH to ".... .... .... .... | .... .... .... .x..",
        LOW to ".... .... .... .... | .... .... .... ...x"
    ),
    beat("Drum & Bass", "Красная зона", 178,
        KICK to "x... ..x. ..x. .... | x..x .... ..x. .x..",
        SNARE to ".... x... .... x... | .... x... .... x..x",
        HAT to "x.xx x.x. x.xx x.x. | x.xx x.x. x.x. .x..",
        CRASH to "x... .... .... .... | .... .... .... ....",
        RIM to ".... ...x .... .x.. | .... ..x. .x.. ....",
        OPEN to ".... .... .... .... | .... .... .... ..x."
    ),

    beat("Amapiano", "Вечерний двор", 109,
        KICK to "x... x... x... x... | x... x... x... ....",
        SHAKER to "x.xx x.xx x.xx x.xx | x.xx x.x. x.xx x.x.",
        RIM to ".... x... .... x...",
        LOW to ".... ..x. .... .x.. | ...x .... ..x. ...x",
        SUB to ".... .... .x.. .... | .... ...x .... x...",
        WOOD to "...x .... .... .... | .... .x.. .... ..x.",
        swing = 53
    ),
    beat("Amapiano", "Тёплый песок", 112,
        KICK to "x... .... x... .... | x... .... x... x...",
        HAT to "..x. ..x. ..x. ..x.",
        CABASA to ".x.x .x.. .x.x .x.. | .x.. .x.x .x.. .x.x",
        CLAP to ".... x... .... x...",
        SUB to ".... ..x. .... .x.. | .... x... ...x ....",
        MID to ".... ...x .... ...x | ..x. .... .... .x..",
        LOW to "...x .... ..x. .... | .... ..x. .... ..x."
    ),
    beat("Amapiano", "Долгий закат", 114,
        KICK to "x... x... x... x...",
        SHAKER to "xxxx x.xx xxxx x.x. | x.xx xxxx x.xx xx..",
        SNAP to ".... ..x. .... x... | .... x... .... ..x.",
        CONGA to "..x. ...x .... ..x. | .... ...x .x.. ....",
        LOW to ".... .x.. ...x .... | ...x .... ..x. .x.x",
        SUB to ".... .... .x.. .... | .... ..x. .... ..x.",
        swing = 55
    ),

    beat("Afrobeats", "Солнечный круг", 98,
        KICK to "x... ..x. x... .x.. | x... .x.. ..x. ....",
        RIM to "...x .... ...x ..x. | ...x ..x. .... ..x.",
        SHAKER to "x.x. x.xx x.x. x.xx",
        CONGA to ".... .x.. ..x. .... | ..x. .... .x.. ...x",
        BONGO to ".... ...x .... ...x | .... ...x ...x ....",
        swing = 53
    ),
    beat("Afrobeats", "Лёгкий парус", 104,
        KICK to "x... ...x .x.. ..x. | x... ..x. x... ...x",
        CLAVE to "...x ..x. .... x... | ...x .... ..x. x...",
        HAT to "..x. .x.. ..x. .x..",
        CABASA to "x... ...x x... ...x | x..x .... x..x ....",
        CONGA to ".... x... ...x .... | .... .x.. .... ..x."
    ),
    beat("Afrobeats", "Перекличка", 111,
        KICK to "x... ..x. .... x... | x... .x.. x... ..x.",
        CLAP to ".... x... ...x .... | .... x... .... x...",
        SHAKER to "x.xx ..xx x.xx ..xx | x.xx ..xx x.xx ..x.",
        BONGO to "...x .... .x.. ..x. | .... ..x. .... ...x",
        WOOD to ".... ...x ..x. .... | ..x. .... ...x ....",
        LOW to ".... .... .... .... | .... ...x .... .x..",
        swing = 56
    ),

    beat("Phonk", "Кассетный дым", 94,
        SUB to "x... .... ..x. .... | x... ...x .... ..x.",
        KICK to ".... ..x. .... .x.. | ...x .... .x.. ....",
        SNARE to ".... x... .... x...",
        HAT to "x.x. x.xx x.x. x... | x.xx ..x. x.x. xxxx",
        COWBELL to "..x. ...x .x.. ..x. | ..x. .x.. ...x ....",
        swing = 54
    ),
    beat("Phonk", "Боковой снос", 136,
        KICK to "x... x... x... x... | x... x... x.x. x...",
        CLAP to ".... x... .... x...",
        COWBELL to "x..x ..x. .x.. x.x. | x..x ..x. .x.x ....",
        HAT to ".... ..xx .... ..xx | .... ..x. .... .xxx",
        OPEN to "..x. .... ..x. ....",
        LOW to ".... .... .... .... | .... .... .... ..x."
    ),
    beat("Phonk", "Гул мотора", 154,
        KICK to "x... .x.. .... ..x. | x..x .... ..x. ....",
        SUB to ".... .... ..x. .... | .... ..x. .... x...",
        SNARE to ".... .... x... .... | .... .... x... ..xx",
        HAT to "x.xx x.xx x.x. xxxx | x.x. xxxx x.xx x...",
        COWBELL to "x.x. ...x .... .x.. | .x.. x... ...x .x..",
        RIM to ".... .... ...x .... | .... .x.. .... ...."
    ),

    beat("Jersey Club", "Три прыжка", 135,
        KICK to "x... x... x..x ..x. | x... x... x..x ..xx",
        CLAP to ".... x... .... x...",
        HAT to "..x. ..x. .x.. .x.. | ..xx ..x. .x.. ....",
        SNAP to "...x .... .... ...x | .... ...x .... .x..",
        HIGH to ".... .... .... .... | .... .... ..x. ...."
    ),
    beat("Jersey Club", "На носках", 141,
        KICK to "x.. x.. x.x .x. | x.. ..x x.x .x.",
        CLAP to "... x.. ... x..",
        HAT to ".x. .x. .x. ..x | .x. .x. .x. ...",
        RIM to "..x ... ... ... | ... ... ... ..x",
        OPEN to "... ... ... ... | ... ... ... x..",
        triplets = true
    ),
    beat("Jersey Club", "Двойной отскок", 148,
        KICK to "x.x. x... x..x ..x. | x... x.x. x..x ..x.",
        SNARE to ".... x... .... x... | .... x... .... x..x",
        SHAKER to ".x.x ..x. ..x. .x.. | ..x. .x.. ..x. .x..",
        STICK to ".... ...x .x.. .... | ...x .... .... .x..",
        SPLASH to "x... .... .... .... | .... .... .... ...."
    )
)
