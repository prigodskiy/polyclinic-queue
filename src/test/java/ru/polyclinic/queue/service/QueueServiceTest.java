package ru.polyclinic.queue.service;

import org.junit.jupiter.api.Test;

import ru.polyclinic.queue.datastructure.DuplicateTicketException;
import ru.polyclinic.queue.model.ClosedTicket;
import ru.polyclinic.queue.model.Ticket;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class QueueServiceTest {
    private static Ticket regular(String card) {
        return new Ticket(card, "Иван Иванович", "101", 2, "79991112233", "1234567812345678");
    }

    @Test
    void addDuplicateThrows() {
        QueueService s = new QueueService();
        s.add(regular("1000"));
        assertThrows(DuplicateTicketException.class, () -> s.add(regular("1000")));
    }

    @Test
    void acceptNextFreesCard() {
        QueueService s = new QueueService();
        s.add(regular("1000"));
        s.acceptNext();
        assertDoesNotThrow(() -> s.add(regular("1000")));
    }

    @Test
    void changePriorityMissingReturnsFalse() {
        assertFalse(new QueueService().changePriority("0000", 1));
    }

    @Test
    void topKZeroReturnsEmpty() {
        QueueService s = new QueueService();
        s.add(regular("1000"));
        assertEquals(0, s.topK(0).length);
    }

    @Test
    void topKMoreThanSizeReturnsAll() {
        QueueService s = new QueueService();
        s.add(regular("1000"));
        s.add(regular("2000"));
        assertEquals(2, s.topK(10).length);
    }

    @Test
    void topKNegativeThrows() {
        QueueService s = new QueueService();
        assertThrows(IllegalArgumentException.class, () -> s.topK(-1));
    }

    @Test
    void mergeKeepsDuplicateDetection() {
        QueueService a = new QueueService();
        QueueService b = new QueueService();
        b.add(regular("1000"));
        a.merge(b);
        assertThrows(DuplicateTicketException.class, () -> a.add(regular("1000")));
        assertTrue(b.isQueueEmpty(), "очередь-источник должна очиститься");
    }

    @Test
    void mergeMovesArchive() {
        QueueService a = new QueueService();
        QueueService b = new QueueService();
        ClosedTicket c = new ClosedTicket(1, "1000", "Иван Иванович", "101", 0,
                "79991112233", "1234567812345678", LocalDateTime.now(), null);
        b.addToArchive(c);
        a.merge(b);
        assertEquals(1, a.archiveSize());
        assertEquals(0, b.archiveSize());
    }

    @Test
    void archiveDedupOnLoad() {
        QueueService s = new QueueService();
        ClosedTicket c = new ClosedTicket(1, "1000", "Иван Иванович", "101", 0,
                "79991112233", "1234567812345678", LocalDateTime.now(), null);
        s.loadAll(List.of(c, c));
        assertEquals(1, s.archiveSize(), "дубликат по id не должен попасть в архив");
    }

    @Test
    void closedTicketCannotBeAddedToQueue() {
        QueueService s = new QueueService();
        ClosedTicket c = new ClosedTicket(1, "1000", "Иван Иванович", "101", 0,
                "79991112233", "1234567812345678", LocalDateTime.now(), null);
        assertThrows(IllegalArgumentException.class, () -> s.add(c));
    }

    @Test
    void removeByCardNumberFreesCard() {
        QueueService s = new QueueService();
        s.add(regular("1000"));
        assertTrue(s.removeByCardNumber("1000"));
        assertDoesNotThrow(() -> s.add(regular("1000")));
    }

    @Test
    void updateMissingIdDoesNotReplaceSameCard() {
        QueueService service = new QueueService();
        Ticket saved = regular("1234");
        service.add(saved);
        assertThrows(java.util.NoSuchElementException.class, () -> service.updateTicket(regular("1234")));
        assertSame(saved, service.peekNext());
    }

    @Test
    void updateChecksStoredType() {
        QueueService service = new QueueService();
        Ticket request = regular("1234");
        ClosedTicket closed = new ClosedTicket(request.getId(), "1234", "Иван Иванович", "101", 2,
                null, null, request.getTakenAt(), null);
        service.addToArchive(closed);
        assertThrows(UnsupportedOperationException.class, () -> service.updateTicket(request));
        assertSame(closed, service.findById(request.getId()));
        assertTrue(service.removeById(closed.getId()));
    }

    @Test
    void importedIdIsReservedForBothQueueAndArchive() {
        QueueService service = new QueueService();
        long id = Ticket.nextIdForUi() + 10;
        ClosedTicket imported = new ClosedTicket(id, "1234", "Иван Иванович", "101", 2,
                null, null, LocalDateTime.now(), null);
        service.loadAll(List.of(imported));
        assertTrue(regular("1235").getId() > id);
        Ticket conflict = new Ticket(id, "5432", "Иван Иванович", "101", 2, null, null, LocalDateTime.now());
        assertThrows(DuplicateTicketException.class, () -> service.add(conflict));
    }

    @Test
    void cancellationAfterStagingKeepsPreviousQueue() {
        QueueService service = new QueueService();
        Ticket original = regular("1234");
        service.add(original);
        var cancel = new java.util.concurrent.atomic.AtomicBoolean();
        var result = service.importTickets(List.of(regular("5432")), true, cancel::get, n -> cancel.set(true));
        assertTrue(result.cancelled());
        assertSame(original, service.peekNext());
        assertEquals(1, service.queueSize());
    }

    @Test
    void mergeReleasesSourceIdsAndCards() {
        QueueService source = new QueueService();
        Ticket ticket = regular("1234");
        source.add(ticket);
        new QueueService().merge(source);
        assertDoesNotThrow(() -> source.add(ticket));
    }
}
