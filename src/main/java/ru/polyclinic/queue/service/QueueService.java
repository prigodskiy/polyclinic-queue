package ru.polyclinic.queue.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.NoSuchElementException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

import ru.polyclinic.queue.datastructure.DuplicateTicketException;
import ru.polyclinic.queue.datastructure.HeapTicketQueueStore;
import ru.polyclinic.queue.datastructure.TicketQueueStore;
import ru.polyclinic.queue.model.ClosedTicket;
import ru.polyclinic.queue.model.TicketValidator;
import ru.polyclinic.queue.model.Ticket;

public final class QueueService {

    private final TicketQueueStore<Ticket> queue = new HeapTicketQueueStore<>();
    private final List<ClosedTicket> archive = new ArrayList<>();

    private final Set<String> knownCards = new HashSet<>();
    private final Set<Long> ids = new HashSet<>();

    public synchronized void add(Ticket ticket) {
        validate(ticket);
        if (!ticket.canEdit()) {
            throw new IllegalArgumentException("закрытый талон нельзя поставить в очередь");
        }
        if (ids.contains(ticket.getId())) throw new DuplicateTicketException(ticket.getId());
        if (!knownCards.add(ticket.getCardNumber())) {
            throw new DuplicateTicketException(ticket.getCardNumber());
        }
        queue.add(ticket);
        ids.add(ticket.getId());
        Ticket.reserveId(ticket.getId());
    }

    public synchronized Ticket acceptNext() {
        Ticket next = queue.poll();
        if (next != null) {
            ids.remove(next.getId());
            knownCards.remove(next.getCardNumber());
        }
        return next;
    }

    public synchronized void updateTicket(Ticket updated) {
        Ticket original = findById(updated.getId());
        if (original == null) throw new NoSuchElementException("Талон не найден");
        if (!original.canEdit()) throw new UnsupportedOperationException("Закрытый талон нельзя редактировать");
        validate(updated);
        if (original.getType() != updated.getType() || !original.getCardNumber().equals(updated.getCardNumber())) {
            throw new IllegalArgumentException("Тип и номер карты нельзя менять");
        }
        queue.removeByCardNumber(original.getCardNumber());
        queue.add(updated);
    }

    public synchronized Ticket peekNext() {
        return queue.isEmpty() ? null : queue.peek();
    }

    public synchronized boolean removeByCardNumber(String cardNumber) {
        Ticket ticket = queue.findByCardNumber(cardNumber);
        if (ticket == null) return false;
        boolean removed = queue.removeByCardNumber(cardNumber);
        if (removed) ids.remove(ticket.getId());
        if (removed) knownCards.remove(cardNumber);
        return removed;
    }

    public synchronized boolean changePriority(String cardNumber, int newUrgency) {
        return queue.changePriority(cardNumber, newUrgency);
    }

    public synchronized Ticket[] topK(int k) { return queue.topK(k); }
    public synchronized int queueSize()      { return queue.size(); }
    public synchronized boolean isQueueEmpty() { return queue.isEmpty(); }

    private static final Object MERGE_LOCK = new Object();

    public void merge(QueueService other) {
        if (other == null || other == this) return;
        synchronized (MERGE_LOCK) {
            synchronized (this) {
                synchronized (other) {
                    importTickets(other.exportAll(), false, () -> false, processed -> {});
                    other.clearAll();
                }
            }
        }
    }

    public synchronized Ticket findById(long id) {
        if (!ids.contains(id)) return null;
        for (ClosedTicket ticket : archive) if (ticket.getId() == id) return ticket;
        for (Ticket ticket : queue.snapshot()) if (ticket.getId() == id) return ticket;
        return null;
    }

    public synchronized boolean removeById(long id) {
        Ticket ticket = findById(id);
        if (ticket == null) return false;
        return ticket.canEdit() ? removeByCardNumber(ticket.getCardNumber()) : removeFromArchive(id);
    }

    public record HeapView(Ticket[] tickets, Set<Integer> visited) {}

    public synchronized HeapView heapView() {
        return new HeapView(queue.snapshot(), getLastVisited());
    }

    public synchronized Ticket[] snapshot() {
        int size = queue.size();
        return size == 0 ? new Ticket[0] : queue.topK(size);
    }

    public synchronized Ticket findByCardNumber(String cardNumber) {
        return queue.findByCardNumber(cardNumber);
    }

    public synchronized void addToArchive(ClosedTicket ticket) {
        validate(ticket);
        if (ids.add(ticket.getId())) {
            Ticket.reserveId(ticket.getId());
            archive.add(ticket);
        }
    }

    public synchronized List<ClosedTicket> getArchive() {
        return List.copyOf(archive);
    }

    public synchronized boolean removeFromArchive(long ticketId) {
        boolean removed = archive.removeIf(t -> t.getId() == ticketId);
        if (removed) {
            ids.remove(ticketId);
        }
        return removed;
    }

    public synchronized int archiveSize() { return archive.size(); }
    public synchronized Ticket[] closedSnapshot() { return archive.toArray(Ticket[]::new); }

    public synchronized void loadAll(List<Ticket> tickets) {
        for (Ticket ticket : tickets) {
            List<String> errors = TicketValidator.validate(ticket);
            if (!errors.isEmpty()) {
                System.err.println("Пропущен битый талон: " + ticket + ". Ошибки: " + errors);
                continue;
            }

            if (!containsDuplicate(ticket)) insert(ticket);
        }
    }

    private static void validate(Ticket ticket) {
        List<String> errors = TicketValidator.validate(ticket);
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("; ", errors));
    }

    private boolean containsDuplicate(Ticket ticket) {
        return ids.contains(ticket.getId()) || (ticket.canEdit() && knownCards.contains(ticket.getCardNumber()));
    }

    private void insert(Ticket ticket) {
        if (ticket instanceof ClosedTicket closed) addToArchive(closed);
        else add(ticket);
    }

    public record ImportResult(int added, int archived, int duplicates, boolean cancelled) {}

    public synchronized ImportResult importTickets(List<Ticket> tickets, boolean replace,
                                                  BooleanSupplier cancelled, IntConsumer progress) {
        QueueService staged = new QueueService();
        int duplicates = 0;
        int processed = 0;
        for (Ticket ticket : tickets) {
            if (cancelled.getAsBoolean()) return new ImportResult(0, 0, 0, true);
            if ((!replace && containsDuplicate(ticket)) || staged.containsDuplicate(ticket)) duplicates++;
            else staged.insert(ticket);
            progress.accept(++processed);
        }
        if (cancelled.getAsBoolean()) return new ImportResult(0, 0, 0, true);
        ImportResult result = new ImportResult(staged.queueSize(), staged.archiveSize(), duplicates, false);
        if (replace) clearAll();
        for (Ticket ticket : staged.exportAll()) insert(ticket);
        return result;
    }

    public synchronized List<Ticket> exportAll() {
        List<Ticket> all = new ArrayList<>();
        for (Ticket ticket : queue.snapshot()) all.add(ticket);
        all.addAll(archive);
        return all;
    }

    public synchronized void clearAll() {
        if (queue instanceof HeapTicketQueueStore<?> heap) heap.clear();
        archive.clear();
        knownCards.clear();
        ids.clear();
    }

    public synchronized void printStructure() {
        if (queue instanceof HeapTicketQueueStore<?> heap) {
            System.out.println("\n" + heap.dump() + "\n");
        }
    }

    public synchronized Set<Integer> getLastVisited() {
        if (queue instanceof HeapTicketQueueStore<?> heap) {
            return heap.getLastVisited();
        }
        return Set.of();
    }
}