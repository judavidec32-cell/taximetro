package co.juliancho.taximetro;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private TextView tTurno, tBateria, tEstado, tValor, tDetalle, tGps, tHistorial;
    private Button bCarrera, bDecir, bTurno;
    private CheckBox[] recargos;
    private static final int[] BITS = {Tarifa.X_APP, Tarifa.X_AEROPUERTO, Tarifa.X_RURAL, Tarifa.X_PARCELACION, Tarifa.X_MOTEL};
    private final Handler h = new Handler(Looper.getMainLooper());
    private Tarifa tarifa;
    private String pendiente;
    private String historialMostrado = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        tTurno = findViewById(R.id.turno);
        tBateria = findViewById(R.id.bateria);
        tEstado = findViewById(R.id.estado);
        tValor = findViewById(R.id.valor);
        tDetalle = findViewById(R.id.detalle);
        tGps = findViewById(R.id.gps);
        tHistorial = findViewById(R.id.historial);
        bCarrera = findViewById(R.id.carrera);
        bDecir = findViewById(R.id.decir);
        bTurno = findViewById(R.id.turnoBtn);

        bCarrera.setOnClickListener(v ->
                enviar(MeterService.carrera ? MeterService.A_CARRERA_OFF : MeterService.A_CARRERA_ON));
        bDecir.setOnClickListener(v -> enviar(MeterService.A_DECIR));
        bTurno.setOnClickListener(v ->
                enviar(MeterService.turno ? MeterService.A_TURNO_OFF : MeterService.A_TURNO_ON));
        findViewById(R.id.ajustes).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        tBateria.setOnClickListener(v -> pedirSinRestriccionBateria());

        recargos = new CheckBox[]{findViewById(R.id.xApp), findViewById(R.id.xAeropuerto),
                findViewById(R.id.xRural), findViewById(R.id.xParcelacion), findViewById(R.id.xMotel)};
        for (int k = 0; k < recargos.length; k++) {
            final int bit = BITS[k];
            recargos[k].setOnClickListener(v -> {
                int x = MeterService.extras ^ bit;
                // Zona rural y parcelación no se acumulan (Art. 4 Par. 2 del decreto)
                if (bit == Tarifa.X_RURAL) x &= ~Tarifa.X_PARCELACION;
                if (bit == Tarifa.X_PARCELACION) x &= ~Tarifa.X_RURAL;
                MeterService.extras = x;
                MeterService.guardar(this);
                refrescar();
            });
        }

        if (!MeterService.vivo) {
            MeterService.cargar(this);
            // Si Android cerró la app en pleno turno, se reanuda solo
            if (MeterService.turno && tienePermiso()) enviar("");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        tarifa = Tarifa.cargar(this);
        h.post(refresco);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(refresco);
    }

    private final Runnable refresco = new Runnable() {
        @Override
        public void run() {
            refrescar();
            h.postDelayed(this, 500);
        }
    };

    private void enviar(String accion) {
        boolean apagar = MeterService.A_TURNO_OFF.equals(accion);
        boolean decir = MeterService.A_DECIR.equals(accion);

        if (!apagar && !decir && !tienePermiso()) {
            pendiente = accion;
            pedirPermisos();
            return;
        }
        Intent i = new Intent(this, MeterService.class).setAction(accion);
        if (apagar || decir) {
            if (MeterService.vivo) {
                startService(i);
            } else if (apagar) {
                MeterService.turno = false;
                MeterService.carrera = false;
                MeterService.guardar(this);
            }
        } else {
            startForegroundService(i);
        }
        refrescar();
    }

    private boolean tienePermiso() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void pedirPermisos() {
        List<String> p = new ArrayList<>();
        p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        p.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(p.toArray(new String[0]), 1);
    }

    @Override
    public void onRequestPermissionsResult(int codigo, String[] permisos, int[] resultados) {
        super.onRequestPermissionsResult(codigo, permisos, resultados);
        if (tienePermiso()) {
            if (pendiente != null) {
                String a = pendiente;
                pendiente = null;
                enviar(a);
            }
        } else {
            tEstado.setText("Sin la ubicación precisa no puedo medir. Actívala en Ajustes del teléfono → Apps → Taxímetro → Permisos → Ubicación.");
        }
    }

    private void pedirSinRestriccionBateria() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) { }
        }
    }

    private void refrescar() {
        if (tarifa == null) tarifa = Tarifa.cargar(this);
        boolean turno = MeterService.turno;
        boolean carrera = MeterService.carrera;
        long ahora = System.currentTimeMillis();

        if (carrera) {
            tValor.setText(Tarifa.pesos(MeterService.valorActual(tarifa)));
            String horario = MeterService.domingoCarrera ? " · recargo dominical/festivo"
                    : MeterService.nocheCarrera ? " · recargo nocturno" : "";
            tEstado.setText("Carrera en curso" + horario);
            tDetalle.setText(Tarifa.km(MeterService.metrosCarrera) + "   ·   "
                    + Tarifa.tiempo(ahora - MeterService.carreraInicio) + "   ·   espera "
                    + Tarifa.tiempo(MeterService.esperaMs));
            bCarrera.setText("TERMINAR Y COBRAR");
        } else if (MeterService.ultimoCobro > 0) {
            tValor.setText(Tarifa.pesos(MeterService.ultimoCobro));
            tEstado.setText("Última carrera · cobra este valor");
            tDetalle.setText(Tarifa.km(MeterService.ultimosMetros) + "   ·   "
                    + Tarifa.tiempo(MeterService.ultimaDuracion) + "   ·   espera "
                    + Tarifa.tiempo(MeterService.ultimaEspera));
            bCarrera.setText("NUEVA CARRERA");
        } else {
            tValor.setText(Tarifa.pesos(tarifa.calcular(0, 0, false, false, MeterService.extras)));
            tEstado.setText(turno ? "Listo para la próxima carrera" : "Toca INICIAR CARRERA al recoger al pasajero");
            tDetalle.setText("0,0 km   ·   0:00   ·   espera 0:00");
            bCarrera.setText("INICIAR CARRERA");
        }

        int x = MeterService.extras;
        for (int k = 0; k < recargos.length; k++) recargos[k].setChecked((x & BITS[k]) != 0);

        bDecir.setEnabled(MeterService.vivo);
        bDecir.setAlpha(MeterService.vivo ? 1f : 0.4f);
        bTurno.setText(turno ? "TERMINAR TURNO" : "INICIAR TURNO");

        String resumen = Tarifa.km(MeterService.metrosTurno) + " · " + MeterService.carrerasTurno
                + " carreras · " + Tarifa.pesos(MeterService.totalTurno);
        if (turno) {
            tTurno.setText("Turno " + Tarifa.tiempo(ahora - MeterService.turnoInicio) + "\n" + resumen);
        } else if (MeterService.turnoInicio > 0) {
            tTurno.setText("Último turno\n" + resumen);
        } else {
            tTurno.setText("Turno apagado");
        }

        long edad = SystemClock.elapsedRealtime() - MeterService.ultimoFix;
        if (!turno) {
            tGps.setText("GPS apagado");
        } else if (MeterService.ultimoFix == 0 || edad > 10000) {
            tGps.setText("GPS: buscando señal…");
        } else {
            tGps.setText(String.format(Locale.US, "GPS: ±%.0f m · %.0f km/h",
                    MeterService.precision, MeterService.velocidad * 3.6f));
        }

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        tBateria.setVisibility(pm.isIgnoringBatteryOptimizations(getPackageName()) ? View.GONE : View.VISIBLE);

        String crudo = MeterService.historialCrudo(this);
        if (!crudo.equals(historialMostrado)) {
            historialMostrado = crudo;
            tHistorial.setText(formatoHistorial(crudo));
        }
    }

    private String formatoHistorial(String crudo) {
        try {
            JSONArray a = new JSONArray(crudo);
            if (a.length() == 0) return "Todavía no hay carreras.";
            SimpleDateFormat f = new SimpleDateFormat("d MMM · h:mm a", Tarifa.CO);
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < a.length() && k < 15; k++) {
                JSONObject o = a.getJSONObject(k);
                if (k > 0) sb.append('\n');
                sb.append(f.format(new Date(o.getLong("t"))))
                        .append("   ").append(Tarifa.km(o.getDouble("m")))
                        .append("   ").append(Tarifa.pesos(o.getLong("v")));
            }
            return sb.toString();
        } catch (Exception e) {
            return "Todavía no hay carreras.";
        }
    }
}
