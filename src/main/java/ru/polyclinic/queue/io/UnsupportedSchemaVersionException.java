package ru.polyclinic.queue.io;

import java.io.IOException;

public final class UnsupportedSchemaVersionException extends IOException {
    public UnsupportedSchemaVersionException(int version) {
        super("Файл создан в более новой версии программы (" + version + ")");
    }
}
