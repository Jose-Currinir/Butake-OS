package cl.butake.tv.inicio;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.Bundle;
import android.os.UserManager;
import android.view.View;

/**
 * Inicio provisional mientras el usuario sigue bloqueado (arranque directo, antes de abrir su almacenamiento).
 *
 * La imagen trae dos FallbackHome con la misma prioridad (Ajustes de teléfono y Ajustes de TV); con ambos Android
 * abre el selector de inicio, que se cierra y se vuelve a abrir sin parar y el arranque se queda en la animación.
 * Esta actividad tiene más prioridad que ellos y funciona igual que FallbackHome: pantalla negra hasta que el
 * usuario se desbloquea; entonces se cierra y Android abre el inicio real (Butake Inicio).
 *
 * Corre antes del desbloqueo: no toca preferencias ni archivos del usuario (están cifrados hasta entonces).
 */
public class Arranque extends Activity {
    private final BroadcastReceiver desbloqueo = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { terminar(); }
    };
    private boolean escuchando;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        View negro = new View(this);
        negro.setBackgroundColor(Color.BLACK);
        setContentView(negro);
        if (desbloqueado()) {
            terminar();
            return;
        }
        registerReceiver(desbloqueo, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
        escuchando = true;
        // Por si el aviso llegó entre la comprobación y el registro.
        if (desbloqueado()) terminar();
    }

    private boolean desbloqueado() {
        UserManager users = getSystemService(UserManager.class);
        return users == null || users.isUserUnlocked();
    }

    private void terminar() {
        if (isFinishing()) return;
        // Ya hay inicio real: se abre de nuevo HOME y Android elige Butake Inicio (mayor prioridad).
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
        overridePendingTransition(0, 0);
    }

    @Override protected void onDestroy() {
        if (escuchando) unregisterReceiver(desbloqueo);
        super.onDestroy();
    }

    @Override public void onBackPressed() { /* Nada: es solo la espera del desbloqueo. */ }
}
