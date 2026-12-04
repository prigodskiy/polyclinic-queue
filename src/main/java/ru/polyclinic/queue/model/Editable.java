package ru.polyclinic.queue.model;

public interface Editable {
    default boolean canEdit() { return true; }

    java.util.List<String> validate();
}