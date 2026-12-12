package co.juliancho.taximetro;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Servicio en primer plano: sigue midiendo con el GPS aunque la pantalla esté apagada
 * o estés usando InDriver, Waze o WhatsApp.
 */
public class MeterService extends Service implements LocationListener {
    static final String A_TURNO_ON = "turno_on";
    static final String A_TURNO_OFF = "turno_off";
    static final String A_CARRERA_ON = "carrera_on";
    static final String A_CARRERA_OFF = "carrera_off";
    static final String A_DECIR = "decir";

    static final String CANAL = "taximetro";
    static final int NOTIF_ID = 7;
    static final String ESTADO = "estado";

    // Estado compartido con la pantalla principal
    static volatile boolean vivo, turno, carrera, nocheCarrera, domingoCarrera;
    static volatile int extras; // recargos marcados a mano (Tarifa.X_*)
    static volatile long turnoInicio, carreraInicio, esperaMs, totalTurno;
    static volatile double metrosTurno, metrosCarrera;
    static volatile int carrerasTurno;
    static volatile long ultimoCobro, ultimaDuracion, ultimaEspera;
    static volatile double ultimosMetros;
    static volatile float precision = -1f, velocidad = 0f;
    static volatile long ultimoFix = 0;

    private LocationManager lm;
    private Location ultima;
    private Handler h;
    private PowerManager.WakeLock wl;
    private TextToSpeech tts;
    private boolean ttsListo, escuchando;
    private long ultimoTick, ultimoGuardado, ultimaNotif;
    private Tarifa tarifa;

    @Override
    public void onCreate() {
        super.onCreate();
        vivo = true;
        h = new Handler(Looper.getMainLooper());
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        tarifa = Tarifa.cargar(this);
        if (!turno) cargar(this);
        crearCanal();
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                int r = tts.setLanguage(Tarifa.CO);
                if (r < 0) r = tts.setLanguage(new Locale("es"));
                ttsListo = r >= 0;
            }
        });
    }

    @Override
    public int onStartCommand(Intent i, int flags, int startId) {
        String a = (i == null || i.getAction() == null) ? "" : i.getAction();
        tarifa = Tarifa.cargar(this);

        boolean primerPlano = subirAPrimerPlano();

        if (A_TURNO_OFF.equals(a)) {
            terminarTurno();
            return START_NOT_STICKY;
        }
        if (!primerPlano) {
            // Android no dejó arrancar: se guarda todo y se reanuda al abrir la app
            guardar(this);
            pararServicio();
            return START_NOT_STICKY;
        }
        if (!turno && !A_TURNO_ON.equals(a) && !A_CARRERA_ON.equals(a)) {
            pararServicio();
            return START_NOT_STICKY;
        }

        if (!turno) iniciarTurno();
        if (A_CARRERA_ON.equals(a)) iniciarCarrera();
        else if (A_CARRERA_OFF.equals(a)) terminarCarrera(true);
        else if (A_DECIR.equals(a)) decirValor();

        adquirirWakeLock();
        escucharGps();
        actualizarNotif();
        return START_STICKY;
    }

    // ---------- Turno y carrera ----------

    private void iniciarTurno() {
        turno = true;
        turnoInicio = System.currentTimeMillis();
        metrosTurno = 0;
        carrerasTurno = 0;
        totalTurno = 0;
        carrera = false;
        metrosCarrera = 0;
        esperaMs = 0;
        ultima = null;
        guardar(this);
    }

    private void terminarTurno() {
        if (carrera) terminarCarrera(false);
        turno = false;
        guardar(this);
        pararServicio();
    }

    private void iniciarCarrera() {
        if (carrera) return;
        carrera = true;
        carreraInicio = System.currentTimeMillis();
        metrosCarrera = 0;
        esperaMs = 0;
        nocheCarrera = Tarifa.esNoche(carreraInicio);
        domingoCarrera = Tarifa.esDomingoOFestivo(carreraInicio);
        ultimoTick = SystemClock.elapsedRealtime();
        guardar(this);
        decir("Carrera iniciada.");
    }

    private void terminarCarrera(boolean hablar) {
        if (!carrera) return;
        long valor = valorActual(tarifa);
        carrera = false;
        extras = 0;
        ultimoCobro = valor;
        ultimosMetros = metrosCarrera;
        ultimaDuracion = System.currentTimeMillis() - carreraInicio;
        ultimaEspera = esperaMs;
        carrerasTurno++;
        totalTurno += valor;
        agregarHistorial(this, carreraInicio, ultimosMetros, ultimaDuracion, valor);
        guardar(this);
        if (hablar) decir("Valor de la carrera: " + valor + " pesos.");
    }

    private void decirValor() {
        if (carrera) {
            long v = valorActual(tarifa);
            decir("Van " + v + " pesos. " + String.format(Tarifa.CO, "%.1f", metrosCarrera / 1000.0) + " kilómetros.");
        } else if (ultimoCobro > 0) {
            decir("La última carrera fue de " + ultimoCobro + " pesos.");
        } else {
            decir("No hay carrera en curso.");
        }
    }

    private void decir(String s) {
        if (tts != null && ttsListo) tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "valor");
    }

    // ---------- GPS ----------

    @SuppressLint("MissingPermission")
    private void escucharGps() {
        if (!escuchando) {
            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper());
                escuchando = true;
            } catch (SecurityException | IllegalArgumentException e) {
                escuchando = false;
            }
        }
        h.removeCallbacks(tick);
        ultimoTick = SystemClock.elapsedRealtime();
        h.post(tick);
    }

    @Override
    public void onLocationChanged(Location loc) {
        ultimoFix = SystemClock.elapsedRealtime();
        precision = loc.hasAccuracy() ? loc.getAccuracy() : -1f;
        if (loc.hasAccuracy() && loc.getAccuracy() > 35f) return; // señal mala: no se cuenta

        if (ultima == null) {
            ultima = loc;
            velocidad = loc.hasSpeed() ? loc.getSpeed() : 0f;
            return;
        }
        float d = ultima.distanceTo(loc);
        double dt = (loc.getElapsedRealtimeNanos() - ultima.getElapsedRealtimeNanos()) / 1e9;
        if (dt <= 0) return;
        float v = loc.hasSpeed() ? loc.getSpeed() : (float) (d / dt);
        velocidad = v;

        if (d / dt > 55) { // salto imposible (> 200 km/h): error del GPS
            ultima = loc;
            return;
        }
        float exactitud = loc.hasAccuracy() ? loc.getAccuracy() : 10f;
        float umbral = Math.max(4f, Math.min(exactitud, 15f));
        if (d < umbral && v < 1.4f) return; // carro quieto: el movimiento es ruido del GPS

        metrosTurno += d;
        if (carrera) metrosCarrera += d;
        ultima = loc;
    }

    // En Android 8 a 10 estos métodos son obligatorios; sin ellos la app se cierra
    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) { }

    @Override
    public void onProviderEnabled(String provider) { }

    @Override
    public void onProviderDisabled(String provider) {
        ultimoFix = 0;
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            long ahora = SystemClock.elapsedRealtime();
            long dt = ahora - ultimoTick;
            ultimoTick = ahora;
            tarifa = Tarifa.cargar(MeterService.this);
            if (carrera && dt > 0 && dt < 10000) {
                boolean fixReciente = ultimoFix > 0 && ahora - ultimoFix < 6000;
                if (fixReciente && velocidad * 3.6f < tarifa.v[Tarifa.VEL_ESPERA]) esperaMs += dt;
            }
            if (ahora - ultimaNotif > 2000) {
                actualizarNotif();
                ultimaNotif = ahora;
            }
            if (ahora - ultimoGuardado > 15000) {
                guardar(MeterService.this);
                ultimoGuardado = ahora;
            }
            if (turno) h.postDelayed(this, 1000);
        }
    };

    // ---------- Notificación ----------

    private void crearCanal() {
        NotificationChannel ch = new NotificationChannel(CANAL, "Taxímetro", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private boolean subirAPrimerPlano() {
        try {
            Notification n = construirNotif();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(NOTIF_ID, n);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private Notification construirNotif() {
        String titulo, texto;
        if (carrera) {
            long v = valorActual(tarifa);
            titulo = "Carrera: " + Tarifa.pesos(v);
            texto = Tarifa.km(metrosCarrera) + " · " + Tarifa.tiempo(System.currentTimeMillis() - carreraInicio)
                    + " · espera " + Tarifa.tiempo(esperaMs);
        } else {
            titulo = "Turno activo · " + Tarifa.km(metrosTurno);
            texto = carrerasTurno + " carreras · " + Tarifa.pesos(totalTurno)
                    + (ultimoFix == 0 ? " · buscando GPS" : "");
        }

        Intent abrir = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent piAbrir = PendingIntent.getActivity(this, 0, abrir,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Icon icono = Icon.createWithResource(this, R.drawable.ic_stat_meter);
        Notification.Builder b = new Notification.Builder(this, CANAL)
                .setSmallIcon(R.drawable.ic_stat_meter)
                .setContentTitle(titulo)
                .setContentText(texto)
                .setContentIntent(piAbrir)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(icono,
                        carrera ? "Terminar carrera" : "Iniciar carrera",
                        accion(carrera ? A_CARRERA_OFF : A_CARRERA_ON, 1)).build())
                .addAction(new Notification.Action.Builder(icono, "Decir valor",
                        accion(A_DECIR, 2)).build());
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    private PendingIntent accion(String a, int codigo) {
        Intent i = new Intent(this, MeterService.class).setAction(a);
        return PendingIntent.getService(this, codigo, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void actualizarNotif() {
        if (!turno) return;
        try {
            getSystemService(NotificationManager.class).notify(NOTIF_ID, construirNotif());
        } catch (Exception ignored) { }
    }

    // ---------- Energía ----------

    private void adquirirWakeLock() {
        if (wl == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "taximetro:turno");
            wl.setReferenceCounted(false);
        }
        if (!wl.isHeld()) wl.acquire(14L * 60 * 60 * 1000); // máximo 14 horas
    }

    private void pararServicio() {
        h.removeCallbacks(tick);
        try {
            lm.removeUpdates(this);
        } catch (Exception ignored) { }
        escuchando = false;
        if (wl != null && wl.isHeld()) wl.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        vivo = false;
        h.removeCallbacks(tick);
        try {
            lm.removeUpdates(this);
        } catch (Exception ignored) { }
        if (wl != null && wl.isHeld()) wl.release();
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
        guardar(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------- Guardado (por si Android cierra la app) ----------

    static void guardar(Context c) {
        c.getSharedPreferences(ESTADO, MODE_PRIVATE).edit()
                .putBoolean("turno", turno)
                .putBoolean("carrera", carrera)
                .putBoolean("noche", nocheCarrera)
                .putBoolean("domingo", domingoCarrera)
                .putInt("extras", extras)
                .putLong("turnoInicio", turnoInicio)
                .putLong("carreraInicio", carreraInicio)
                .putLong("esperaMs", esperaMs)
                .putLong("totalTurno", totalTurno)
                .putFloat("metrosTurno", (float) metrosTurno)
                .putFloat("metrosCarrera", (float) metrosCarrera)
                .putInt("carrerasTurno", carrerasTurno)
                .putLong("ultimoCobro", ultimoCobro)
                .putLong("ultimaDuracion", ultimaDuracion)
                .putLong("ultimaEspera", ultimaEspera)
                .putFloat("ultimosMetros", (float) ultimosMetros)
                .apply();
    }

    static void cargar(Context c) {
        SharedPreferences p = c.getSharedPreferences(ESTADO, MODE_PRIVATE);
        turno = p.getBoolean("turno", false);
        carrera = p.getBoolean("carrera", false);
        nocheCarrera = p.getBoolean("noche", false);
        domingoCarrera = p.getBoolean("domingo", false);
        extras = p.getInt("extras", 0);
        turnoInicio = p.getLong("turnoInicio", 0);
        carreraInicio = p.getLong("carreraInicio", 0);
        esperaMs = p.getLong("esperaMs", 0);
        totalTurno = p.getLong("totalTurno", 0);
        metrosTurno = p.getFloat("metrosTurno", 0f);
        metrosCarrera = p.getFloat("metrosCarrera", 0f);
        carrerasTurno = p.getInt("carrerasTurno", 0);
        ultimoCobro = p.getLong("ultimoCobro", 0);
        ultimaDuracion = p.getLong("ultimaDuracion", 0);
        ultimaEspera = p.getLong("ultimaEspera", 0);
        ultimosMetros = p.getFloat("ultimosMetros", 0f);
    }

    static void agregarHistorial(Context c, long inicio, double metros, long duracion, long valor) {
        SharedPreferences p = c.getSharedPreferences(ESTADO, MODE_PRIVATE);
        try {
            JSONArray viejo = new JSONArray(p.getString("historial", "[]"));
            JSONObject o = new JSONObject();
            o.put("t", inicio);
            o.put("m", metros);
            o.put("d", duracion);
            o.put("v", valor);
            JSONArray nuevo = new JSONArray();
            nuevo.put(o);
            for (int k = 0; k < viejo.length() && k < 199; k++) nuevo.put(viejo.get(k));
            p.edit().putString("historial", nuevo.toString()).apply();
        } catch (Exception ignored) { }
    }

    static long valorActual(Tarifa t) {
        return t.calcular(metrosCarrera, esperaMs, nocheCarrera, domingoCarrera, extras);
    }

    static String historialCrudo(Context c) {
        return c.getSharedPreferences(ESTADO, MODE_PRIVATE).getString("historial", "[]");
    }
}
