package com.freelancehub.calendar;

import java.time.LocalDate;

/** Jour férié d'un pays ; {@code tentative} : date lunaire estimée, à confirmer. */
public record Holiday(LocalDate date, String label, boolean tentative) {}
