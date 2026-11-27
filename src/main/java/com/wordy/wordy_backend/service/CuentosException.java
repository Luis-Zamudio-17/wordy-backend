package com.wordy.wordy_backend.service;

/** Error "esperado" del módulo (nivel bloqueado, datos incompletos…): lleva el código HTTP y un mensaje para el niño. */
public class CuentosException extends RuntimeException {
    private final int estado;

    public CuentosException(int estado, String mensaje) {
        super(mensaje);
        this.estado = estado;
    }

    public int getEstado() { return estado; }
}
