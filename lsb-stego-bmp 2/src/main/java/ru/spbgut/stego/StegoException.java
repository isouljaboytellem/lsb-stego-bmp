package ru.spbgut.stego;

/**
 * Исключение, возникающее при ошибках стеганографических операций
 * (неверный формат файла, недостаток места, повреждённые данные и т.д.).
 */
public class StegoException extends Exception {

    public StegoException(String message) {
        super(message);
    }

    public StegoException(String message, Throwable cause) {
        super(message, cause);
    }
}