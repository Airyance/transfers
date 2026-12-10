package com.bancocordillera.transfers.domain.service;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;
import java.util.Set;

public final class CalculadoraFechaContable {

    private static final ZoneId ZONA_BOGOTA = ZoneId.of("America/Bogota");
    private static final LocalTime HORA_CORTE = LocalTime.of(20, 0);

    private CalculadoraFechaContable() {
    }

    public static LocalDate calcular(Instant fechaHoraUtc, Set<LocalDate> festivos) {
        Objects.requireNonNull(fechaHoraUtc, "La fecha/hora UTC es obligatoria");
        Set<LocalDate> diasFestivos = festivos == null ? Set.of() : festivos;

        ZonedDateTime bogotaDateTime = fechaHoraUtc.atZone(ZONA_BOGOTA);
        LocalDate candidata = bogotaDateTime.toLocalDate();

        if (!bogotaDateTime.toLocalTime().isBefore(HORA_CORTE)) {
            candidata = candidata.plusDays(1);
        }

        while (esNoHabil(candidata, diasFestivos)) {
            candidata = candidata.plusDays(1);
        }

        return candidata;
    }

    private static boolean esNoHabil(LocalDate fecha, Set<LocalDate> festivos) {
        DayOfWeek dia = fecha.getDayOfWeek();
        return dia == DayOfWeek.SATURDAY
                || dia == DayOfWeek.SUNDAY
                || festivos.contains(fecha);
    }
}
