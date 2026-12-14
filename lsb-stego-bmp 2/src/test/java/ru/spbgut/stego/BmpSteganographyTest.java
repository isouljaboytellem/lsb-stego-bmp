package ru.spbgut.stego;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Модульные тесты для {@link BmpSteganography}.
 * Покрывают корректный обход пикселей (с padding), bfOffBits,
 * top-down/bottom-up, ёмкость, повреждённые файлы и LSB-плоскость.
 */
class BmpSteganographyTest {

    private BmpSteganography stego;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        stego = new BmpSteganography();
    }

    /**
     * Создаёт 24-битный BMP.
     *
     * @param width       ширина
     * @param height      абсолютная высота
     * @param topDown     true → biHeight отрицательный
     * @param extraHeader дополнительные байты между BITMAPINFOHEADER и пикселями
     *                    (увеличивает bfOffBits)
     */
    private Path createTestBmp(int width, int height, boolean topDown, int extraHeader) throws IOException {
        int rowStride = ((width * 3 + 3) / 4) * 4;
        int imageSize = rowStride * height;
        int dibSize = 40;
        int pixelOffset = 14 + dibSize + extraHeader;
        int fileSize = pixelOffset + imageSize;

        ByteBuffer buf = ByteBuffer.allocate(fileSize).order(ByteOrder.LITTLE_ENDIAN);

        // BITMAPFILEHEADER
        buf.put((byte) 'B');
        buf.put((byte) 'M');
        buf.putInt(fileSize);
        buf.putShort((short) 0);
        buf.putShort((short) 0);
        buf.putInt(pixelOffset);

        // BITMAPINFOHEADER
        buf.putInt(dibSize);
        buf.putInt(width);
        buf.putInt(topDown ? -height : height);
        buf.putShort((short) 1);   // planes
        buf.putShort((short) 24);  // bitCount
        buf.putInt(0);             // BI_RGB
        buf.putInt(imageSize);
        buf.putInt(2835);
        buf.putInt(2835);
        buf.putInt(0);
        buf.putInt(0);

        // extra header bytes (palette / gap)
        for (int i = 0; i < extraHeader; i++) {
            buf.put((byte) 0xAA);
        }

        // Pixel data: distinctive values + visible padding
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                buf.put((byte) ((x + y) & 0xFE));       // B (LSB=0)
                buf.put((byte) ((x * 2) & 0xFE));       // G
                buf.put((byte) ((y * 3) & 0xFE));       // R
            }
            for (int p = width * 3; p < rowStride; p++) {
                buf.put((byte) 0x7F); // padding — не должен использоваться как слот
            }
        }

        Path path = tempDir.resolve(String.format("test_%dx%d_%s_off%d.bmp",
                width, height, topDown ? "td" : "bu", pixelOffset));
        Files.write(path, buf.array());
        return path;
    }

    private Path createTestBmp(int width, int height) throws IOException {
        return createTestBmp(width, height, false, 0);
    }

    @Test
    @DisplayName("Успешное вложение и извлечение короткого текста")
    void embedAndExtract_success() throws Exception {
        Path src = createTestBmp(32, 32);
        Path dst = tempDir.resolve("stego.bmp");

        String message = "Привет, стеганография НЗБ!";
        stego.embed(src, message, dst);
        assertEquals(message, stego.extract(dst));
    }

    @Test
    @DisplayName("Вложение пустой строки")
    void embedEmptyString() throws Exception {
        Path src = createTestBmp(16, 16);
        Path dst = tempDir.resolve("empty.bmp");

        stego.embed(src, "", dst);
        assertEquals("", stego.extract(dst));
    }

    @Test
    @DisplayName("Кириллица и Unicode")
    void embedUnicode() throws Exception {
        Path src = createTestBmp(40, 40);
        Path dst = tempDir.resolve("unicode.bmp");

        String message = "Тест: 你好 · € · \n\t";
        stego.embed(src, message, dst);
        assertEquals(message, stego.extract(dst));
    }

    @Test
    @DisplayName("Изображение с padding (ширина не кратна 4)")
    void embedWithPadding() throws Exception {
        // width=5 → rowStride = 16, padding = 1 байт на строку
        Path src = createTestBmp(5, 8);
        Path dst = tempDir.resolve("pad.bmp");

        String message = "PAD12";
        stego.embed(src, message, dst);
        assertEquals(message, stego.extract(dst));

        // Проверяем, что байты padding не изменились
        byte[] original = Files.readAllBytes(src);
        byte[] stegoBytes = Files.readAllBytes(dst);
        int rowStride = ((5 * 3 + 3) / 4) * 4; // 16
        int offset = 54;
        for (int row = 0; row < 8; row++) {
            int padPos = offset + row * rowStride + 15; // последний байт строки — padding
            assertEquals(original[padPos], stegoBytes[padPos],
                    "Padding byte must remain unchanged at row " + row);
        }
    }

    @Test
    @DisplayName("Нестандартный bfOffBits (extra header bytes)")
    void nonStandardOffset() throws Exception {
        Path src = createTestBmp(20, 20, false, 16); // bfOffBits = 14+40+16 = 70
        Path dst = tempDir.resolve("offset.bmp");

        String message = "offset-test";
        stego.embed(src, message, dst);
        assertEquals(message, stego.extract(dst));
    }

    @Test
    @DisplayName("Top-down BMP (отрицательная высота)")
    void topDownImage() throws Exception {
        Path src = createTestBmp(24, 16, true, 0);
        Path dst = tempDir.resolve("topdown.bmp");

        String message = "top-down works";
        stego.embed(src, message, dst);
        assertEquals(message, stego.extract(dst));
    }

    @Test
    @DisplayName("Ёмкость = width × height × 3 слотов")
    void capacityCalculation() throws Exception {
        Path src = createTestBmp(10, 10); // 100 пикселей × 3 = 300 слотов
        int capacity = stego.getMaxMessageLength(src);
        // (300 - 32) / 8 = 33.5 → 33 байта
        assertEquals(33, capacity);
    }

    @Test
    @DisplayName("Превышение ёмкости на 1 байт")
    void capacityExceededByOne() throws Exception {
        Path src = createTestBmp(10, 10);
        int max = stego.getMaxMessageLength(src);
        Path dst = tempDir.resolve("overflow.bmp");

        String tooLong = "A".repeat(max + 1);
        StegoException ex = assertThrows(StegoException.class,
                () -> stego.embed(src, tooLong, dst));
        assertTrue(ex.getMessage().contains("Недостаточно места"));
    }

    @Test
    @DisplayName("Точная максимальная длина проходит")
    void exactMaxLength() throws Exception {
        Path src = createTestBmp(10, 10);
        int max = stego.getMaxMessageLength(src);
        Path dst = tempDir.resolve("exact.bmp");

        String msg = "B".repeat(max);
        stego.embed(src, msg, dst);
        assertEquals(msg, stego.extract(dst));
    }

    @Test
    @DisplayName("Не-BMP файл")
    void nonBmpThrows() throws Exception {
        Path fake = tempDir.resolve("fake.bmp");
        Files.writeString(fake, "not a bitmap");
        assertThrows(StegoException.class, () -> stego.extract(fake));
    }

    @Test
    @DisplayName("Обрезанный файл")
    void truncatedFile() throws Exception {
        Path src = createTestBmp(20, 20);
        byte[] data = Files.readAllBytes(src);
        Path truncated = tempDir.resolve("trunc.bmp");
        Files.write(truncated, java.util.Arrays.copyOf(data, 30));
        assertThrows(StegoException.class, () -> stego.extract(truncated));
    }

    @Test
    @DisplayName("Неверная глубина цвета")
    void wrongBitCount() throws Exception {
        Path src = createTestBmp(8, 8);
        byte[] data = Files.readAllBytes(src);
        // bitCount at offset 28
        data[28] = 32;
        data[29] = 0;
        Path bad = tempDir.resolve("32bit.bmp");
        Files.write(bad, data);
        StegoException ex = assertThrows(StegoException.class, () -> stego.extract(bad));
        assertTrue(ex.getMessage().contains("24"));
    }

    @Test
    @DisplayName("Извлечение из чистого файла без вложения")
    void extractFromCleanImage() throws Exception {
        Path src = createTestBmp(16, 16);
        try {
            stego.extract(src);
        } catch (StegoException e) {
            assertFalse(e.getMessage().isBlank());
        }
    }

    @Test
    @DisplayName("LSB-плоскость использует только цветовые слоты")
    void lsbPlaneOnlyColorSlots() throws Exception {
        Path src = createTestBmp(5, 4); // с padding
        byte[] plane = stego.createLsbPlaneImage(src);
        assertEquals('B', plane[0]);
        assertEquals('M', plane[1]);

        int rowStride = ((5 * 3 + 3) / 4) * 4;
        int offset = 54;
        for (int row = 0; row < 4; row++) {
            int padPos = offset + row * rowStride + 15;
            assertEquals((byte) 0x7F, plane[padPos], "Padding must stay untouched in LSB plane");
        }
    }

    @Test
    @DisplayName("Повторное извлечение идемпотентно")
    void extractIdempotent() throws Exception {
        Path src = createTestBmp(30, 30);
        Path dst = tempDir.resolve("idem.bmp");
        String msg = "идемпотентность";

        stego.embed(src, msg, dst);
        assertEquals(msg, stego.extract(dst));
        assertEquals(msg, stego.extract(dst));
    }

    @Test
    @DisplayName("Заголовок BMP не изменяется при вложении")
    void headerUnchanged() throws Exception {
        Path src = createTestBmp(12, 12);
        Path dst = tempDir.resolve("hdr.bmp");
        stego.embed(src, "header-check", dst);

        byte[] orig = Files.readAllBytes(src);
        byte[] stegoBytes = Files.readAllBytes(dst);
        for (int i = 0; i < 54; i++) {
            assertEquals(orig[i], stegoBytes[i], "Header byte " + i + " changed");
        }
    }
}
