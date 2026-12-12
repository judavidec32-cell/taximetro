package co.juliancho.taximetro;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends Activity {
    private final EditText[] campos = new EditText[Tarifa.CLAVES.length];

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_settings);

        LinearLayout lista = findViewById(R.id.campos);
        int textoSuave = getColor(R.color.suave);
        int textoFuerte = getColor(R.color.texto);
        int margen = dp(18);

        for (int i = 0; i < campos.length; i++) {
            TextView etiqueta = new TextView(this);
            etiqueta.setText(Tarifa.NOMBRES[i]);
            etiqueta.setTextColor(textoSuave);
            etiqueta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            LinearLayout.LayoutParams pe = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pe.topMargin = margen;
            lista.addView(etiqueta, pe);

            EditText campo = new EditText(this);
            campo.setInputType(InputType.TYPE_CLASS_NUMBER);
            campo.setTextColor(textoFuerte);
            campo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            campo.setSelectAllOnFocus(true);
            lista.addView(campo, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(56)));
            campos[i] = campo;
        }
        mostrar(Tarifa.cargar(this).v);

        findViewById(R.id.guardar).setOnClickListener(v -> guardar());
        findViewById(R.id.restaurar).setOnClickListener(v -> {
            mostrar(Tarifa.DECRETO);
            Toast.makeText(this, "Tarifas del decreto cargadas. Toca GUARDAR para usarlas.", Toast.LENGTH_LONG).show();
        });
    }

    private void mostrar(long[] valores) {
        for (int i = 0; i < campos.length; i++) campos[i].setText(String.valueOf(valores[i]));
    }

    private int dp(int x) {
        return Math.round(x * getResources().getDisplayMetrics().density);
    }

    private long numero(EditText e) {
        String s = e.getText().toString().replaceAll("[^0-9]", "");
        if (s.isEmpty() || s.length() > 9) return -1;
        return Long.parseLong(s);
    }

    private void guardar() {
        Tarifa t = new Tarifa();
        for (int i = 0; i < campos.length; i++) {
            long n = numero(campos[i]);
            boolean malo = n < 0
                    || ((i == Tarifa.METROS || i == Tarifa.SEGUNDOS) && n < 1)
                    || (i == Tarifa.VEL_ESPERA && (n < 1 || n > 60));
            if (malo) {
                campos[i].setError("Revisa este valor");
                campos[i].requestFocus();
                return;
            }
            t.v[i] = n;
        }
        t.guardar(this);
        Toast.makeText(this, "Tarifas guardadas", Toast.LENGTH_SHORT).show();
        finish();
    }
}
