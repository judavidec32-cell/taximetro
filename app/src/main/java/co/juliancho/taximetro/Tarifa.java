package co.juliancho.taximetro;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.NumberFormat;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Tarifas y cálculo del valor. Valores por defecto: Decreto 20261000001075 del 11 de marzo
 * de 2026, Alcaldía de Popayán (Art. 2; parcelación según Art. 4 Par. 2). Vigentes desde el 20/03/2026.
 */
final class Tarifa {
    static final String PREFS = "tarifa";
    static final Locale CO = new Locale("es", "CO");

    static final int BANDERAZO = 0, CAIDA = 1, METROS = 2, SEGUNDOS = 3, MINIMA = 4, NOCHE = 5,
            DOMINGO = 6, APP = 7, AEROPUERTO = 8, RURAL = 9, PARCELACION = 10, MOTEL = 11,
            REDONDEO = 12, VEL_ESPERA = 13;

    static final String[] CLAVES = {
            "banderazo", "valor_caida", "metros_caida", "segundos_caida", "minima", "rec_noche",
            "rec_domingo", "rec_app", "rec_aeropuerto", "rec_rural", "rec_parcelacion", "rec_motel",
            "redondeo", "vel_espera"};

    static final String[] NOMBRES = {
            "Banderazo (arranque)",
            "Valor de cada caída",
            "Metros por caída",
            "Segundos de espera por caída",
            "Carrera mínima",
            "Recargo nocturno (7 p. m. a 6 a. m.)",
            "Recargo dominical o festivo",
            "Recargo puerta a puerta (app o radio)",
            "Recargo aeropuerto",
            "Recargo zona rural",
            "Recargo parcelación",
            "Recargo moteles",
            "Redondear a (pesos; 1 = valor exacto)",
            "Cuenta espera por debajo de (km/h)"};

    static final long[] DECRETO = {3025, 121, 80, 60, 6900, 800, 900, 600, 1500, 3200, 4000, 2300, 100, 5};

    // Recargos que se marcan a mano en cada carrera
    static final int X_APP = 1, X_AEROPUERTO = 2, X_RURAL = 4, X_PARCELACION = 8, X_MOTEL = 16;

    final long[] v = new long[DECRETO.length];

    static Tarifa cargar(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Tarifa t = new Tarifa();
        for (int i = 0; i < CLAVES.length; i++) t.v[i] = p.getLong(CLAVES[i], DECRETO[i]);
        return t;
    }

    void guardar(Context c) {
        SharedPreferences.Editor e = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        for (int i = 0; i < CLAVES.length; i++) e.putLong(CLAVES[i], v[i]);
        e.apply();
    }

    /**
     * Banderazo + una caída por cada 80 m recorridos o cada 60 s de espera; nunca menos que la mínima.
     * Luego suma recargos: nocturno o dominical/festivo (el mayor, no ambos) y los marcados a mano.
     * Rural y parcelación no se acumulan (Art. 4 Par. 2).
     */
    long calcular(double metros, long esperaMs, boolean noche, boolean domingo, int extras) {
        long metrosCaida = Math.max(1, v[METROS]);
        long msCaida = Math.max(1, v[SEGUNDOS]) * 1000L;
        long caidas = (long) (metros / metrosCaida) + esperaMs / msCaida;
        long total = v[BANDERAZO] + caidas * v[CAIDA];
        if (total < v[MINIMA]) total = v[MINIMA];

        long horario = 0;
        if (noche) horario = v[NOCHE];
        if (domingo) horario = Math.max(horario, v[DOMINGO]);
        total += horario;

        if ((extras & X_APP) != 0) total += v[APP];
        if ((extras & X_AEROPUERTO) != 0) total += v[AEROPUERTO];
        if ((extras & X_PARCELACION) != 0) total += v[PARCELACION];
        else if ((extras & X_RURAL) != 0) total += v[RURAL];
        if ((extras & X_MOTEL) != 0) total += v[MOTEL];

        long r = v[REDONDEO];
        if (r > 1) total = ((total + r / 2) / r) * r;
        return total;
    }

    static boolean esNoche(long ms) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(ms);
        int h = cal.get(Calendar.HOUR_OF_DAY);
        return h >= 19 || h < 6;
    }

    static boolean esDomingoOFestivo(long ms) {
        LocalDate f = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate();
        return f.getDayOfWeek() == DayOfWeek.SUNDAY || festivos(f.getYear()).contains(f);
    }

    /** Festivos de Colombia (Ley 51 de 1983, "Ley Emiliani"). */
    static List<LocalDate> festivos(int y) {
        List<LocalDate> l = new ArrayList<>();
        l.add(LocalDate.of(y, 1, 1));
        l.add(LocalDate.of(y, 5, 1));
        l.add(LocalDate.of(y, 7, 20));
        l.add(LocalDate.of(y, 8, 7));
        l.add(LocalDate.of(y, 12, 8));
        l.add(LocalDate.of(y, 12, 25));
        int[][] trasladables = {{1, 6}, {3, 19}, {6, 29}, {8, 15}, {10, 12}, {11, 1}, {11, 11}};
        for (int[] t : trasladables) l.add(lunes(LocalDate.of(y, t[0], t[1])));
        LocalDate p = pascua(y);
        l.add(p.minusDays(3));  // Jueves Santo
        l.add(p.minusDays(2));  // Viernes Santo
        l.add(p.plusDays(43));  // Ascensión
        l.add(p.plusDays(64));  // Corpus Christi
        l.add(p.plusDays(71));  // Sagrado Corazón
        return l;
    }

    private static LocalDate lunes(LocalDate d) {
        while (d.getDayOfWeek() != DayOfWeek.MONDAY) d = d.plusDays(1);
        return d;
    }

    private static LocalDate pascua(int y) {
        int a = y % 19, b = y / 100, c = y % 100, d = b / 4, e = b % 4, f = (b + 8) / 25,
                g = (b - f + 1) / 3, h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4,
                q = (32 + 2 * e + 2 * i - h - k) % 7, m = (a + 11 * h + 22 * q) / 451,
                mes = (h + q - 7 * m + 114) / 31, dia = ((h + q - 7 * m + 114) % 31) + 1;
        return LocalDate.of(y, mes, dia);
    }

    static String pesos(long valor) {
        return "$ " + NumberFormat.getIntegerInstance(CO).format(valor);
    }

    static String km(double metros) {
        return String.format(CO, "%.1f km", metros / 1000.0);
    }

    static String tiempo(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60, ss = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, ss)
                : String.format(Locale.US, "%d:%02d", m, ss);
    }
}
