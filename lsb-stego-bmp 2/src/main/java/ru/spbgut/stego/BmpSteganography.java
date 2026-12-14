package ru.spbgut.stego;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Стеганография НЗБ (LSB) для 24-битных несжатых BMP.
 * <p>
 * Вложение выполняется только в цветовые каналы B, G, R пикселей.
 * Байт выравнивания строк (padding) и любые данные за пределами
 * пиксельного массива не используются. Смещение пиксельных данных
 * читается из поля bfOffBits. Поддерживаются изображения с положительной
 * (bottom-up) и отрицательной (top-down) высотой.
 * </p>
 * <p>
 * В начало полезной нагрузки записывается 32-битный префикс длины
 * сообщения (big-endian), затем байты UTF-8.
 * </p>
 *
 * @author Course Work
 * @version 1.1
 */
public class BmpSteganography {

    private static final Logger log = LogManager.getLogger(BmpSteganography.class);

    /** Количество битовых слотов, резервируемых под 32-битный префикс длины. */
    private static final int LENGTH_SLOTS = 32;

    /**
     * Описание разобранного 24-битного BMP, достаточное для обхода пикселей.
     */
    static final class BmpInfo {
        final int width;
        final int height;          // абсолютное значение
        final boolean topDown;     // true, если biHeight < 0
        final int bitsPerPixel;
        final int compression;
        final int pixelOffset;     // bfOffBits
        final int rowStride;       // байт в строке с padding
        final int pixelDataSize;   // rowStride * height
        final long capacitySlots;  // width * height * 3

        BmpInfo(int width, int height, boolean topDown, int bitsPerPixel, int compression,
                int pixelOffset, int rowStride, int pixelDataSize, long capacitySlots) {
            this.width = width;
            this.height = height;
            this.topDown = topDown;
            this.bitsPerPixel = bitsPerPixel;
            this.compression = compression;
            this.pixelOffset = pixelOffset;
            this.rowStride = rowStride;
            this.pixelDataSize = pixelDataSize;
            this.capacitySlots = capacitySlots;
        }
    }

    /**
     * Встраивает текстовое сообщение в BMP-изображение.
     *
     * @param sourcePath исходный 24-битный BMP
     * @param message    текст (не null; пустая строка допускается)
     * @param outputPath путь для сохранения стего-изображения
     */
    public void embed(Path sourcePath, String message, Path outputPath) throws StegoException {
        if (message == null) {
            throw new StegoException("Сообщение не может быть null");
        }
        log.info("Начало вложения сообщения ({} символов, UTF-8) в {}", message.length(), sourcePath);

        byte[] fileBytes = readFile(sourcePath);
        BmpInfo info = parseAndValidate(fileBytes);

        byte[] messageBytes = message.getBytes(StandardCharsets.UTF_8);
        long payloadBits = LENGTH_SLOTS + (long) messageBytes.length * 8L;

        if (payloadBits > info.capacitySlots) {
            throw new StegoException(String.format(
                    "Недостаточно места: нужно %d битовых слотов, доступно %d (width×height×3)",
                    payloadBits, info.capacitySlots));
        }

        ByteBuffer lengthBuffer = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN);
        lengthBuffer.putInt(messageBytes.length);
        byte[] payload = new byte[4 + messageBytes.length];
        System.arraycopy(lengthBuffer.array(), 0, payload, 0, 4);
        System.arraycopy(messageBytes, 0, payload, 4, messageBytes.length);

        byte[] result = Arrays.copyOf(fileBytes, fileBytes.length);
        List<Integer> slots = buildPixelSlotIndices(info);
        embedBitsIntoSlots(result, slots, payload);

        try {
            Files.write(outputPath, result);
            log.info("Сообщение успешно вложено. Результат: {}", outputPath);
        } catch (IOException e) {
            log.error("Ошибка записи {}", outputPath, e);
            throw new StegoException("Не удалось сохранить стего-изображение: " + e.getMessage(), e);
        }
    }

    /**
     * Извлекает текстовое сообщение из стего-изображения.
     */
    public String extract(Path stegoPath) throws StegoException {
        log.info("Начало извлечения из {}", stegoPath);

        byte[] fileBytes = readFile(stegoPath);
        BmpInfo info = parseAndValidate(fileBytes);
        List<Integer> slots = buildPixelSlotIndices(info);

        if (slots.size() < LENGTH_SLOTS) {
            throw new StegoException("Изображение слишком маленькое: нет 32 слотов для префикса длины");
        }

        byte[] lengthBytes = extractBitsFromSlots(fileBytes, slots, 0, 4);
        int messageLength = ByteBuffer.wrap(lengthBytes).order(ByteOrder.BIG_ENDIAN).getInt();

        if (messageLength < 0) {
            throw new StegoException("Некорректная длина сообщения: " + messageLength
                    + ". Возможно, вложение отсутствует или данные повреждены.");
        }

        long neededSlots = LENGTH_SLOTS + (long) messageLength * 8L;
        if (neededSlots > slots.size()) {
            throw new StegoException(String.format(
                    "Заявленная длина сообщения (%d байт) не помещается в доступные %d слотов",
                    messageLength, slots.size()));
        }

        byte[] messageBytes = extractBitsFromSlots(fileBytes, slots, 4, messageLength);
        String message = new String(messageBytes, StandardCharsets.UTF_8);

        log.info("Сообщение извлечено ({} байт UTF-8)", messageLength);
        return message;
    }

    /**
     * Формирует BMP, в котором каждый цветовой канал отражает только свой младший бит
     * (0 → 0x00, 1 → 0xFF). Используются те же пиксельные слоты, что и при вложении.
     */
    public byte[] createLsbPlaneImage(Path sourcePath) throws StegoException {
        log.info("Формирование LSB-плоскости для {}", sourcePath);

        byte[] fileBytes = readFile(sourcePath);
        BmpInfo info = parseAndValidate(fileBytes);
        List<Integer> slots = buildPixelSlotIndices(info);

        byte[] result = Arrays.copyOf(fileBytes, fileBytes.length);
        for (int idx : slots) {
            int lsb = fileBytes[idx] & 0x01;
            result[idx] = (byte) (lsb == 1 ? 0xFF : 0x00);
        }
        // padding и заголовок остаются без изменений

        log.info("LSB-плоскость сформирована ({} слотов)", slots.size());
        return result;
    }

    public void saveLsbPlane(Path sourcePath, Path outputPath) throws StegoException {
        byte[] plane = createLsbPlaneImage(sourcePath);
        try {
            Files.write(outputPath, plane);
            log.info("LSB-плоскость сохранена в {}", outputPath);
        } catch (IOException e) {
            throw new StegoException("Не удалось сохранить LSB-плоскость: " + e.getMessage(), e);
        }
    }

    /**
     * Максимальная длина сообщения в байтах UTF-8.
     */
    public int getMaxMessageLength(Path sourcePath) throws StegoException {
        byte[] fileBytes = readFile(sourcePath);
        BmpInfo info = parseAndValidate(fileBytes);
        long maxBytes = Math.max(0L, (info.capacitySlots - LENGTH_SLOTS) / 8L);
        if (maxBytes > Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        return (int) maxBytes;
    }

    // ==================== Разбор и валидация BMP ====================

    BmpInfo parseAndValidate(byte[] data) throws StegoException {
        if (data == null || data.length < 14) {
            throw new StegoException("Файл слишком маленький для BMP-заголовка");
        }
        if (data[0] != 'B' || data[1] != 'M') {
            throw new StegoException("Файл не является BMP (отсутствует сигнатура BM)");
        }

        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);

        int bfOffBits = buf.getInt(10);
        if (bfOffBits < 14 || bfOffBits >= data.length) {
            throw new StegoException("Некорректное смещение пиксельных данных (bfOffBits=" + bfOffBits + ")");
        }

        if (data.length < bfOffBits + 1) {
            throw new StegoException("Файл обрезан: нет данных после заголовка");
        }

        // DIB header начинается сразу после 14-байтового BITMAPFILEHEADER
        if (data.length < 18) {
            throw new StegoException("Недостаточно данных для DIB-заголовка");
        }
        int biSize = buf.getInt(14);
        if (biSize < 40) {
            throw new StegoException("Неподдерживаемый размер DIB-заголовка: " + biSize
                    + " (ожидается ≥ 40 для BITMAPINFOHEADER)");
        }
        if (14 + biSize > bfOffBits) {
            throw new StegoException("DIB-заголовок пересекается с областью пиксельных данных");
        }
        if (14 + biSize > data.length) {
            throw new StegoException("Файл обрезан внутри DIB-заголовка");
        }

        int width = buf.getInt(18);
        int heightRaw = buf.getInt(22);
        int planes = buf.getShort(26) & 0xFFFF;
        int bitCount = buf.getShort(28) & 0xFFFF;
        int compression = buf.getInt(30);

        if (width <= 0) {
            throw new StegoException("Некорректная ширина изображения: " + width);
        }
        if (heightRaw == 0) {
            throw new StegoException("Высота изображения равна нулю");
        }

        boolean topDown = heightRaw < 0;
        int height = Math.abs(heightRaw);

        if (planes != 1) {
            throw new StegoException("Поддерживается только planes = 1, получено: " + planes);
        }
        if (bitCount != 24) {
            throw new StegoException("Поддерживаются только 24-битные BMP. Текущая глубина: " + bitCount);
        }
        if (compression != 0) {
            throw new StegoException("Поддерживаются только несжатые BMP (BI_RGB = 0). compression=" + compression);
        }

        // rowStride с выравниванием по 4 байтам
        long rowStrideLong = (( (long) width * 3L + 3L) / 4L) * 4L;
        if (rowStrideLong > Integer.MAX_VALUE) {
            throw new StegoException("Слишком большая ширина строки");
        }
        int rowStride = (int) rowStrideLong;

        long pixelDataSizeLong = rowStrideLong * height;
        if (pixelDataSizeLong > Integer.MAX_VALUE) {
            throw new StegoException("Слишком большой массив пикселей");
        }
        int pixelDataSize = (int) pixelDataSizeLong;

        if ((long) bfOffBits + pixelDataSize > data.length) {
            throw new StegoException(String.format(
                    "Файл обрезан: нужно %d байт пиксельных данных с offset %d, в файле только %d байт",
                    pixelDataSize, bfOffBits, data.length));
        }

        long capacitySlots;
        try {
            capacitySlots = Math.multiplyExact(Math.multiplyExact((long) width, (long) height), 3L);
        } catch (ArithmeticException e) {
            throw new StegoException("Переполнение при расчёте ёмкости изображения", e);
        }

        return new BmpInfo(width, height, topDown, bitCount, compression,
                bfOffBits, rowStride, pixelDataSize, capacitySlots);
    }

    /**
     * Строит список индексов байтов, соответствующих цветовым каналам B, G, R
     * в порядке обхода: строки сверху вниз (с учётом top-down/bottom-up),
     * внутри строки — слева направо, каналы B→G→R.
     * Padding в список не попадает.
     */
    List<Integer> buildPixelSlotIndices(BmpInfo info) {
        List<Integer> slots = new ArrayList<>((int) Math.min(info.capacitySlots, Integer.MAX_VALUE));

        for (int row = 0; row < info.height; row++) {
            // В файле bottom-up: первая строка в файле — нижняя строка изображения.
            // Для единообразия обходим строки изображения сверху вниз.
            int fileRow = info.topDown ? row : (info.height - 1 - row);
            int rowStart = info.pixelOffset + fileRow * info.rowStride;

            for (int x = 0; x < info.width; x++) {
                int pixelOffset = rowStart + x * 3;
                slots.add(pixelOffset);     // B
                slots.add(pixelOffset + 1); // G
                slots.add(pixelOffset + 2); // R
            }
        }
        return slots;
    }

    // ==================== Битовые операции по слотам ====================

    private void embedBitsIntoSlots(byte[] image, List<Integer> slots, byte[] payload) {
        int bitIndex = 0;
        for (byte b : payload) {
            for (int bit = 7; bit >= 0; bit--) {
                int bitValue = (b >> bit) & 1;
                int bytePos = slots.get(bitIndex);
                image[bytePos] = (byte) ((image[bytePos] & 0xFE) | bitValue);
                bitIndex++;
            }
        }
    }

    private byte[] extractBitsFromSlots(byte[] image, List<Integer> slots, int startByte, int count) {
        byte[] result = new byte[count];
        int startBit = startByte * 8;

        for (int i = 0; i < count; i++) {
            byte value = 0;
            for (int bit = 7; bit >= 0; bit--) {
                int slotIndex = startBit + i * 8 + (7 - bit);
                int bytePos = slots.get(slotIndex);
                int lsb = image[bytePos] & 0x01;
                value = (byte) (value | (lsb << bit));
            }
            result[i] = value;
        }
        return result;
    }

    private byte[] readFile(Path path) throws StegoException {
        try {
            return Files.readAllBytes(path);
        } catch (IOException e) {
            log.error("Ошибка чтения файла {}", path, e);
            throw new StegoException("Не удалось прочитать файл: " + path + " — " + e.getMessage(), e);
        }
    }
}