package ru.polyclinic.queue.io;

import ru.polyclinic.queue.model.Ticket;
import java.util.List;

public record SerializerResult(List<Ticket> tickets, int version, List<CsvRowError> errors) {
    public SerializerResult(List<Ticket> tickets, int version) {
        this(tickets, version, List.of());
    }

    public SerializerResult {
        tickets = List.copyOf(tickets);
        errors = List.copyOf(errors);
    }
}