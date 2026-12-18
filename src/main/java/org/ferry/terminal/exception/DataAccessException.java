package org.ferry.terminal.exception;

/**
 * НЕПРОВЕРЯЕМОЕ исключение (RuntimeException).
 * Обертывает технические ошибки JDBC (SQLException), чтобы слой
 * бизнес-логики не зависел от java.sql и не обязан объявлять throws.
 */
public class DataAccessException extends RuntimeException {

    public DataAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
