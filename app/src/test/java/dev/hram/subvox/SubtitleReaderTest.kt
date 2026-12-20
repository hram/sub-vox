package dev.hram.subvox

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleReaderTest {
    private val projectDir get() = File(checkNotNull(System.getProperty("subvox.projectDir")) { "Не задан subvox.projectDir" })
    private val profile get() = AlgorithmProfile.parse(JSONObject(File(projectDir, "src/main/assets/profiles/gta6.json").readText()))
    private val tessdataDir get() = File(projectDir, "src/main/assets/tessdata").absolutePath

    private fun reader() = SubtitleOcr(profile, TesseractCliEngine(tessdataDir)).also { it.prepare() }

    @Test
    fun loadsGta6ProfileFromAssets() {
        val profile = profile
        assertEquals("gta6", profile.id)
        assertEquals("GTA 6", profile.title)
        assertEquals("max", profile.mask.channel)
        assertEquals(185, profile.mask.highThreshold)
        assertEquals(125, profile.mask.lowThreshold)
        assertEquals(2, profile.gate.consecutiveReadings)
        assertEquals(320L, profile.camera.readIntervalMs)
    }

    private data class RegressionCrop(
        val asset: String,
        val frameWidth: Int,
        val frameHeight: Int,
        val left: Int,
        val top: Int,
        val lines: List<String>,
    )

    private val regressionCrops = listOf(
        RegressionCrop(
            asset = "gta6_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 400, top = 850,
            lines = listOf(
                "Он может плакать, умолять, ссаться в штаны...",
                "Кэл, я нашел Донни. Уходи отсюда. Встретимся у Брайана.",
                "Найдите вход в хижину.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_beach_subtitles.bmp",
            frameWidth = 1600, frameHeight = 900, left = 350, top = 790,
            lines = listOf("Джейсон: Не знал, что ламантины так далеко заплывают..."),
        ),
        RegressionCrop(
            asset = "gta6_boat_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 620, top = 880,
            lines = listOf(
                "Я б не отказался от вашей помощи.",
                "Лагерь на одном из тех островков.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_bow_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 630, top = 915,
            lines = listOf(
                "Черт... Щас начнется.",
                "Удерживайте",
                "чтобы открыть снаряжение.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_swamp_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 580, top = 870,
            lines = listOf(
                "Я не хочу с ними связываться. Они...",
                "ссут кровью и пытают детенышей животных.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_shed_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 620, top = 900,
            lines = listOf(
                "Чего ты ждешь? Развяжи меня.",
                "Развяжите Донни.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_plane_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 540, top = 850,
            lines = listOf(
                "Отдай мне оружие, а? Нельзя оставлять улики,",
                "которые могут привести к той стычке.",
                "Приводнитесь рядом с доками.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_night_car_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 720, top = 970,
            lines = listOf("Сядьте в свою машину."),
        ),
        RegressionCrop(
            asset = "gta6_night_truck_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 540, top = 865,
            lines = listOf(
                "Машина-то еще на ходу? Выглядит так себе.",
                "Не хочешь подлатать ее у Джоуи?",
                "Доберитесь до дома Кэла.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_scope_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 330, top = 880,
            lines = listOf("Я говорю, ты опоздал. На несколько часов."),
        ),
        RegressionCrop(
            asset = "gta6_plane_wide_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 340, top = 830,
            lines = listOf(
                "Отдай мне оружие, а? Нельзя оставлять улики,",
                "которые могут привести к той стычке.",
                "Приводнитесь рядом с доками.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_comment_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 340, top = 930,
            lines = listOf("Или типа «Мы вас из-под земли достанем»?"),
        ),
        RegressionCrop(
            asset = "gta6_car_dialog_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 500, top = 920,
            lines = listOf("тебя единственного не хочется назвать мразью."),
        ),
        RegressionCrop(
            asset = "gta6_stilt_house_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 700, top = 920,
            lines = listOf("Да так, крышу чиню."),
        ),
        RegressionCrop(
            asset = "gta6_boat_pivo_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 540, top = 920,
            lines = listOf("Кэл: Нет, я не хочу пиво, я больше не пью."),
        ),
        RegressionCrop(
            asset = "gta6_donni_fish_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 500, top = 920,
            lines = listOf(
                "Донни: Эге-гей! Рыбка в воде, ребята! За работу!",
                "Следуйте за самолетом.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_dive_load_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 500, top = 870,
            lines = listOf(
                "Кэл: У-у-у, ну дела... Эй, эй. Что бы ни случилось,",
                "нырять я не буду!",
                "Заберите груз.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_pier_plane_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 530, top = 910,
            lines = listOf(
                "Вот так. Идеально. Теперь погнали на причал.",
                "Перегоните самолет к причалу Брайана.",
            ),
        ),
        RegressionCrop(
            asset = "gta6_kitchen_dialog_subtitles.bmp",
            frameWidth = 1920, frameHeight = 1080, left = 430, top = 865,
            lines = listOf(
                "Мэнди: или... в какой спортзал ходит...",
                "Джейсон: М-да. Это называется преследованием, Мэнди.",
            ),
        ),
    )

    @Test
    fun readsGta6SubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[0])

    @Test
    fun readsGta6BeachSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[1])

    @Test
    fun readsGta6BoatSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[2])

    @Test
    fun readsGta6BowSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[3])

    @Test
    fun readsGta6SwampSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[4])

    @Test
    fun readsGta6ShedSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[5])

    @Test
    fun readsGta6PlaneSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[6])

    @Test
    fun readsGta6NightCarSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[7])

    @Test
    fun readsGta6NightTruckSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[8])

    @Test
    fun readsGta6ScopeSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[9])

    @Test
    fun readsGta6PlaneWideSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[10])

    @Test
    fun readsGta6CommentSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[11])

    @Test
    fun readsGta6CarDialogSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[12])

    @Test
    fun readsGta6StiltHouseSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[13])

    @Test
    fun readsGta6BoatPivoSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[14])

    @Test
    fun readsGta6DonniFishSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[15])

    @Test
    fun readsGta6DiveLoadSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[16])

    @Test
    fun readsGta6PierPlaneSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[17])

    @Test
    fun readsGta6KitchenDialogSubtitleRegressionCrop() = assertRegressionCrop(regressionCrops[18])

    @Test
    fun detectsSubtitleLayoutsAcrossGta6Frames() {
        val cases = listOf(
            0 to SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE,
            1 to SubtitleLayoutKind.SINGLE_LINE,
            2 to SubtitleLayoutKind.ONE_PHRASE,
            3 to SubtitleLayoutKind.ONE_PHRASE,
            4 to SubtitleLayoutKind.ONE_PHRASE,
            5 to SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE,
            6 to SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE,
            7 to SubtitleLayoutKind.SINGLE_LINE,
            8 to SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE,
            9 to SubtitleLayoutKind.SINGLE_LINE,
            10 to SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE,
            11 to SubtitleLayoutKind.SINGLE_LINE,
            12 to SubtitleLayoutKind.SINGLE_LINE,
            13 to SubtitleLayoutKind.SINGLE_LINE,
            14 to SubtitleLayoutKind.SINGLE_LINE,
            15 to SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE,
            16 to SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE,
            17 to SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE,
            18 to SubtitleLayoutKind.TWO_SPEAKERS,
        )
        for ((index, expected) in cases) {
            val layout = layoutForCrop(regressionCrops[index])
            val description = "${regressionCrops[index].asset}: kind=${layout.kind} lines=" +
                layout.lines.joinToString { "y=${it.top}..${it.bottom} h=${it.height} color=${"%.2f".format(it.coloredPrefixFraction)} obj=${it.objective}" }
            assertEquals(description, expected, layout.kind)
            assertTrue(description, layout.hasText)
            if (expected == SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE) {
                assertTrue(description, layout.lines.last().objective)
                assertTrue(description, layout.lines.dropLast(1).none { it.objective })
            }
        }
    }

    @Test
    fun detectsAbsentTextWithoutRunningOcr() {
        val blank = TestImages.Image(981, 137, IntArray(981 * 137) { 0xff101010.toInt() })
        val layout = SubtitleLayoutAnalyzer(profile).analyze(ImageSource(blank), Region(0.0, 0.0, 1.0, 1.0))
        assertEquals(SubtitleLayoutKind.NONE, layout.kind)
        assertTrue(!layout.hasText)
    }

    private fun layoutForCrop(crop: RegressionCrop): SubtitleLayout {
        val image = loadImage(crop.asset)
        val source = CropSource(crop.frameWidth, crop.frameHeight, image, crop.left, crop.top)
        val region = Region(
            (crop.left + 0.25) / crop.frameWidth,
            (crop.top + 0.25) / crop.frameHeight,
            (image.width - 0.5) / crop.frameWidth,
            (image.height - 0.5) / crop.frameHeight,
        )
        return SubtitleLayoutAnalyzer(profile).analyze(source, region)
    }

    private fun assertRegressionCrop(crop: RegressionCrop) {
        val image = loadImage(crop.asset)
        val source = CropSource(crop.frameWidth, crop.frameHeight, image, crop.left, crop.top)
        val region = Region(
            (crop.left + 0.25) / crop.frameWidth,
            (crop.top + 0.25) / crop.frameHeight,
            (image.width - 0.5) / crop.frameWidth,
            (image.height - 0.5) / crop.frameHeight,
        )
        reader().use { reader ->
            val result = reader.read(source, region)
            val text = normalize(result)
            crop.lines.forEach { line ->
                assertTrue("${crop.asset}: $line\n$result", text.contains(normalize(line)))
            }
        }
    }

    private fun loadImage(asset: String): TestImages.Image =
        checkNotNull(checkNotNull(javaClass.classLoader).getResourceAsStream("regression/$asset")) { "Нет тестового кадра $asset" }.use {
            TestImages.readBmp(it)
        }

    private fun normalize(text: String) = text.lowercase()
        .map { if (it.isLetterOrDigit()) it else ' ' }
        .joinToString("")
        .replace(Regex("\\s+"), " ")
        .trim()

    @Test
    fun readsRussianOnlyInsideTheSelectedArea() {
        val frame = loadImage("synthetic_outside_subtitle.bmp")
        reader().use { reader ->
            assertEquals("Мы уже почти дома", reader.read(ImageSource(frame), Region(0.0, 0.55, 1.0, 0.4)))
        }
    }

    @Test
    fun repeatsOnlyAfterSubtitleDisappears() {
        val gate = SubtitleGate(profile)
        val line = "Мы уже почти дома"
        assertNull(gate.accept(line))
        assertEquals(line, gate.accept(line))
        assertNull(gate.accept(line))
        repeat(3) { assertNull(gate.accept("")) }
        assertNull(gate.accept(line))
        assertEquals(line, gate.accept(line))
    }

    @Test
    fun toleratesOneChangingLetterInALongSubtitle() {
        val gate = SubtitleGate(profile)
        val line = "Сегодня мы добрались до берега"
        val misread = "Сегодня мы добрапись до берега"
        assertNull(gate.accept(misread))
        assertEquals(line, gate.accept(line))
        assertNull(gate.accept(misread))
        assertNull(gate.accept(line))
    }

    @Test
    fun readsOutlinedTextAcrossLightAndDarkBackgrounds() {
        val frame = loadImage("synthetic_outlined_text.bmp")
        reader().use { reader ->
            val result = reader.read(ImageSource(frame), Region(0.25, 0.85, 0.46, 0.092))
            assertTrue(result, result.lowercase().contains("добрались до берега"))
        }
    }

    private class ImageSource(private val image: TestImages.Image) : PixelSource {
        override val width get() = image.width
        override val height get() = image.height
        override fun regionPixels(left: Int, top: Int, width: Int, height: Int): IntArray {
            if (left == 0 && top == 0 && width == image.width && height == image.height) return image.pixels
            val result = IntArray(width * height)
            for (y in 0 until height) {
                System.arraycopy(image.pixels, (top + y) * image.width + left, result, y * width, width)
            }
            return result
        }
    }

    private class CropSource(
        override val width: Int,
        override val height: Int,
        private val crop: TestImages.Image,
        private val left: Int,
        private val top: Int,
    ) : PixelSource {
        override fun regionPixels(left: Int, top: Int, width: Int, height: Int): IntArray {
            require(left == this.left && top == this.top && width == crop.width && height == crop.height) {
                "Область сканирования не совпадает с тестовой вырезкой"
            }
            return crop.pixels
        }
    }

}
