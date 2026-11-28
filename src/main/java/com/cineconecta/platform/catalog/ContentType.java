package com.cineconecta.platform.catalog;

public enum ContentType {
    MOVIE("Película"), DOCUMENTARY("Documental"), SERIES("Serie");

    private final String label;

    ContentType(String label) {
        this.label = label;
    }

    /** Nombre para mostrar en pantalla (el nombre del enum es técnico y está en inglés). */
    public String label() {
        return label;
    }
}
