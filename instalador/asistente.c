#include <gtk/gtk.h>
#include <stdlib.h>
#include <string.h>
#include <sys/reboot.h>
#include <unistd.h>

#define ASSETS "/usr/share/butake/"
#define DISK_TOOL "/usr/local/sbin/butake-disco"

static GtkWidget *window, *title, *description, *disks, *confirmation, *bar, *status, *back, *next;
static int step;
static int disk_count;
static GSubprocess *installer;
static GDataInputStream *output;
/* Modo automático (BUTAKE_AUTO=1 en la línea del kernel): con un solo disco interno, instala tras 10 s
 * salvo que se cancele, y al terminar reinicia solo hacia el disco (BootNext). */
static gboolean automatic;
static guint timer_id;
static int remaining;
static void start_countdown(int page);

/* Mismo lenguaje visual que Butake Inicio: fondo grafito, tarjeta de vidrio, botón principal blanco y foco visible
 * (se maneja con teclado o mando sin mouse). */
static const char *style =
    "window { background-color: #0f1113; background-image: radial-gradient(circle at 30% 20%, #23282d 0%, #0f1113 70%);"
    "  color: #f4f5f6; }"
    "box.card { background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.10); border-radius: 28px;"
    "  padding: 40px 44px; }"
    "label { color: #f4f5f6; }"
    "label.brand { font-size: 18px; font-weight: bold; color: #e8eaed; }"
    "label.step { font-size: 14px; color: #8f969d; letter-spacing: 1px; }"
    "label.title { font-size: 34px; font-weight: bold; }"
    "label.body { font-size: 17px; color: #b9bec4; }"
    "button { border-radius: 14px; padding: 12px 26px; font-size: 17px; font-weight: bold; color: #f4f5f6;"
    "  background: rgba(255,255,255,0.10); border: none; box-shadow: none; text-shadow: none; }"
    "button:hover { background: rgba(255,255,255,0.16); }"
    "button:focus { box-shadow: 0 0 0 3px rgba(255,255,255,0.55); }"
    "button.suggested-action { background: #ffffff; color: #111315; }"
    "button.suggested-action label { color: #111315; }"
    "button.suggested-action:hover { background: #e9ebed; }"
    "button.suggested-action:disabled { background: rgba(255,255,255,0.12); }"
    "button.suggested-action:disabled label { color: #7d848b; }"
    "combobox button { padding: 12px 18px; }"
    "checkbutton label { font-size: 17px; color: #f4f5f6; }"
    "checkbutton check { border-radius: 6px; min-width: 22px; min-height: 22px; background: rgba(255,255,255,0.10);"
    "  border: 1px solid rgba(255,255,255,0.35); color: #111315; }"
    "checkbutton check:checked { background: #ffffff; border-color: #ffffff; color: #111315; }"
    "checkbutton:focus { box-shadow: 0 0 0 3px rgba(255,255,255,0.45); border-radius: 10px; }"
    "combobox box, combobox cellview { color: #f4f5f6; }"
    "menu, .menu, combobox window menu { background: #1d2024; border: 1px solid rgba(255,255,255,0.12);"
    "  border-radius: 12px; padding: 6px; }"
    "menuitem { color: #f4f5f6; padding: 12px 16px; border-radius: 8px; font-size: 16px; }"
    "menuitem label { color: #f4f5f6; }"
    "menuitem:hover { background: rgba(255,255,255,0.14); }"
    "progressbar trough { min-height: 10px; border-radius: 5px; background: rgba(255,255,255,0.12); border: none; }"
    "progressbar progress { min-height: 10px; border-radius: 5px; background: #ffffff; border: none; }";

static GtkWidget *step_label;

static void update_buttons(void)
{
    gboolean enabled = step == 0 || step == 4 || step == 5 || step == 6 ||
        (step == 1 && gtk_combo_box_get_active(GTK_COMBO_BOX(disks)) >= 0) ||
        (step == 2 && gtk_toggle_button_get_active(GTK_TOGGLE_BUTTON(confirmation)));
    gtk_widget_set_sensitive(next, enabled);
}

static void show_page(int page)
{
    step = page;
    const char *titles[] = {
        "Instala Butake OS", "Elige el disco", "Confirma la instalación",
        "Instalando Butake OS", "Butake OS está listo", "La instalación se detuvo",
        "Instalación automática"
    };
    const char *bodies[] = {
        "Convierte este equipo en una TV con Butake OS. Tarda unos 5 minutos y borra el disco que elijas.",
        "Butake OS se instalará en este disco. Si no aparece, revisa que esté conectado y que tenga al menos 16 GB.",
        "", "No apagues el equipo ni retires el USB. Tarda unos 5 minutos.",
        "Retira el USB y pulsa Reiniciar. Al encender, sigue en la TV la guía «Prepara tu Butake OS».",
        "No se completó. Revisa el registro o vuelve a intentarlo: el USB no se modificó.",
        ""
    };
    const char *buttons[] = { "Comenzar", "Siguiente", "Borrar e instalar", "Instalando…", "Reiniciar", "Ver registro",
        "Instalar ahora" };
    const char *steps[] = { "PASO 1 DE 3", "PASO 2 DE 3", "PASO 3 DE 3", "", "", "", "" };
    gtk_label_set_text(GTK_LABEL(step_label), steps[step]);
    gtk_widget_set_visible(step_label, step <= 2);

    gtk_label_set_text(GTK_LABEL(title), titles[step]);
    gtk_label_set_text(GTK_LABEL(description), bodies[step]);
    if (step == 2) {
        char *selection = gtk_combo_box_text_get_active_text(GTK_COMBO_BOX_TEXT(disks));
        char *message = g_strdup_printf("Se borrará todo lo que tiene este disco:\n\n%s", selection);
        gtk_label_set_text(GTK_LABEL(description), message);
        g_free(message);
        g_free(selection);
        gtk_toggle_button_set_active(GTK_TOGGLE_BUTTON(confirmation), FALSE);
    }
    gtk_widget_set_visible(disks, step == 1);
    gtk_widget_set_visible(confirmation, step == 2);
    gtk_widget_set_visible(bar, step == 3);
    gtk_widget_set_visible(status, step == 3);
    if (step == 6) {
        char *selection = gtk_combo_box_text_get_active_text(GTK_COMBO_BOX_TEXT(disks));
        char *message = g_strdup_printf("Se borrarán todos los archivos y particiones de este disco:\n%s\n\n"
            "Pulsa Enter para empezar ya o cualquier otra tecla para cancelar.", selection);
        gtk_label_set_text(GTK_LABEL(description), message);
        g_free(message);
        g_free(selection);
    }
    if (step == 4 && automatic) {
        gtk_label_set_text(GTK_LABEL(description),
            "El equipo se reiniciará solo y arrancará desde el disco. Puedes retirar el USB cuando quieras. "
            "Al encender, sigue en la TV la guía «Prepara tu Butake OS».");
    }
    gtk_widget_set_visible(back, step == 1 || step == 2 || step == 6);
    gtk_button_set_label(GTK_BUTTON(back), step == 6 ? "Cancelar" : "Atrás");
    gtk_button_set_label(GTK_BUTTON(next), buttons[step]);
    update_buttons();
    if (step == 2)
        gtk_widget_grab_focus(confirmation);
    else if (gtk_widget_get_sensitive(next))
        gtk_widget_grab_focus(next);
}

static void read_progress(GObject *stream, GAsyncResult *result, gpointer context)
{
    (void) context;
    char *line = g_data_input_stream_read_line_finish(G_DATA_INPUT_STREAM(stream), result, NULL, NULL);
    if (!line) {
        gboolean success = g_subprocess_wait_check(installer, NULL, NULL);
        g_clear_object(&output);
        g_clear_object(&installer);
        if (success && automatic)
            start_countdown(4);
        else
            show_page(success ? 4 : 5);
        return;
    }

    char *text = strchr(line, '\t');
    if (text != NULL) {
        gtk_progress_bar_set_fraction(GTK_PROGRESS_BAR(bar), atoi(line) / 100.0);
        gtk_label_set_text(GTK_LABEL(status), text + 1);
    }
    g_free(line);
    g_data_input_stream_read_line_async(output, G_PRIORITY_DEFAULT, NULL, read_progress, NULL);
}

static void stop_timer(void)
{
    if (timer_id) {
        g_source_remove(timer_id);
        timer_id = 0;
    }
}

static void start_install(void)
{
    stop_timer();
    show_page(3);
    GSubprocessLauncher *launcher = g_subprocess_launcher_new(G_SUBPROCESS_FLAGS_STDOUT_PIPE);
    g_subprocess_launcher_set_stderr_file_path(launcher, "/tmp/butake-instalacion.log");
    installer = g_subprocess_launcher_spawn(launcher, NULL, DISK_TOOL, "instalar",
        gtk_combo_box_get_active_id(GTK_COMBO_BOX(disks)), NULL);
    g_object_unref(launcher);
    if (!installer) {
        show_page(5);
        return;
    }
    output = g_data_input_stream_new(g_subprocess_get_stdout_pipe(installer));
    g_data_input_stream_read_line_async(output, G_PRIORITY_DEFAULT, NULL, read_progress, NULL);
}

static void restart(void)
{
    sync();
    if (reboot(RB_AUTOBOOT) != 0) {
        gtk_label_set_text(GTK_LABEL(description),
            "No se pudo reiniciar automáticamente. Reinicia el equipo con el botón de encendido.");
    }
}

/* Cuenta regresiva: antes de instalar (paso 6) y antes de reiniciar al terminar (paso 4). */
static gboolean tick(gpointer data)
{
    (void) data;
    remaining--;
    if (remaining <= 0) {
        timer_id = 0;
        if (step == 6)
            start_install();
        else if (step == 4)
            restart();
        return G_SOURCE_REMOVE;
    }
    char *text = g_strdup_printf(step == 6 ? "Instalando Butake OS en %d s" : "Reiniciando en %d s", remaining);
    gtk_label_set_text(GTK_LABEL(title), text);
    g_free(text);
    return G_SOURCE_CONTINUE;
}

static void start_countdown(int page)
{
    show_page(page);
    remaining = 11;
    tick(NULL);
    timer_id = g_timeout_add_seconds(1, tick, NULL);
}

static void cancel_automatic(void)
{
    stop_timer();
    automatic = FALSE;
    show_page(1);
}

static gboolean key_pressed(GtkWidget *widget, GdkEventKey *event, gpointer data)
{
    (void) widget;
    (void) data;
    if (step != 6)
        return FALSE;
    if (event->keyval == GDK_KEY_Return || event->keyval == GDK_KEY_KP_Enter) {
        start_install();
        return TRUE;
    }
    cancel_automatic();
    return TRUE;
}

static void advance(void)
{
    if (step == 6) {
        start_install();
        return;
    }
    if (step < 2) {
        show_page(step == 0 && disk_count == 1 ? 2 : step + 1);
        return;
    }
    if (step == 4) {
        restart();
        return;
    }
    if (step == 5) {
        g_spawn_command_line_async("/usr/bin/l3afpad /tmp/butake-instalacion.log", NULL);
        return;
    }
    start_install();
}

static void previous(void)
{
    if (step == 6) {
        cancel_automatic();
        return;
    }
    show_page(step == 2 && disk_count == 1 ? 0 : step - 1);
}

static GtkWidget *label(const char *text, const char *class_name)
{
    GtkWidget *widget = gtk_label_new(text);
    gtk_label_set_xalign(GTK_LABEL(widget), 0);
    gtk_label_set_line_wrap(GTK_LABEL(widget), TRUE);
    gtk_label_set_max_width_chars(GTK_LABEL(widget), 55);
    gtk_style_context_add_class(gtk_widget_get_style_context(widget), class_name);
    return widget;
}

static void load_disks(void)
{
    char *stdout_text = NULL;
    int exit_status = 0;
    if (g_spawn_command_line_sync(DISK_TOOL " listar", &stdout_text, NULL, &exit_status, NULL) &&
        exit_status == 0 && stdout_text) {
        char **lines = g_strsplit(stdout_text, "\n", -1);
        for (char **line = lines; *line; ++line) {
            char *separator = strchr(*line, '\t');
            if (separator) {
                *separator = '\0';
                gtk_combo_box_text_append(GTK_COMBO_BOX_TEXT(disks), *line, separator + 1);
            }
        }
        g_strfreev(lines);
    }
    g_free(stdout_text);
    GtkTreeModel *model = gtk_combo_box_get_model(GTK_COMBO_BOX(disks));
    disk_count = gtk_tree_model_iter_n_children(model, NULL);
    if (disk_count == 1)
        gtk_combo_box_set_active(GTK_COMBO_BOX(disks), 0);
}

int main(int argc, char **argv)
{
    gtk_init(&argc, &argv);
    GtkCssProvider *css = gtk_css_provider_new();
    gtk_css_provider_load_from_data(css, style, -1, NULL);
    gtk_style_context_add_provider_for_screen(gdk_screen_get_default(),
        GTK_STYLE_PROVIDER(css), GTK_STYLE_PROVIDER_PRIORITY_APPLICATION);
    g_object_unref(css);

    window = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_title(GTK_WINDOW(window), "Instalación de Butake OS");
    GdkDisplay *display = gtk_widget_get_display(window);
    GdkRectangle screen;
    gdk_monitor_get_geometry(gdk_display_get_monitor(display, 0), &screen);
    gtk_window_set_decorated(GTK_WINDOW(window), FALSE);
    gtk_window_set_default_size(GTK_WINDOW(window), screen.width, screen.height);
    gtk_window_move(GTK_WINDOW(window), screen.x, screen.y);

    GtkWidget *frame = gtk_alignment_new(.5, .5, 0, 0);
    gtk_container_add(GTK_CONTAINER(window), frame);
    GtkWidget *card = gtk_box_new(GTK_ORIENTATION_VERTICAL, 20);
    gtk_widget_set_size_request(card, 640, 400);
    gtk_style_context_add_class(gtk_widget_get_style_context(card), "card");
    gtk_container_add(GTK_CONTAINER(frame), card);

    GtkWidget *header = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 12);
    GdkPixbuf *logo = gdk_pixbuf_new_from_file_at_scale(ASSETS "logo.png", 48, 48, TRUE, NULL);
    GtkWidget *image = gtk_image_new_from_pixbuf(logo);
    if (logo)
        g_object_unref(logo);
    gtk_box_pack_start(GTK_BOX(header), image, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(header), label("Butake OS", "brand"), FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(card), header, FALSE, FALSE, 0);

    step_label = label("", "step");
    gtk_box_pack_start(GTK_BOX(card), step_label, FALSE, FALSE, 0);
    title = label("", "title");
    description = label("", "body");
    disks = gtk_combo_box_text_new();
    confirmation = gtk_check_button_new_with_label("Sí, borrar este disco e instalar Butake OS");
    bar = gtk_progress_bar_new();
    status = label("Preparando la instalación…", "body");
    gtk_box_pack_start(GTK_BOX(card), title, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(card), description, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(card), disks, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(card), confirmation, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(card), bar, FALSE, FALSE, 0);
    gtk_box_pack_start(GTK_BOX(card), status, FALSE, FALSE, 0);

    GtkWidget *footer = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 10);
    back = gtk_button_new_with_label("Atrás");
    next = gtk_button_new_with_label("Siguiente");
    gtk_style_context_add_class(gtk_widget_get_style_context(next), "suggested-action");
    gtk_box_pack_end(GTK_BOX(footer), next, FALSE, FALSE, 0);
    gtk_box_pack_end(GTK_BOX(footer), back, FALSE, FALSE, 0);
    gtk_box_pack_end(GTK_BOX(card), footer, FALSE, FALSE, 0);

    g_signal_connect(disks, "changed", G_CALLBACK(update_buttons), NULL);
    g_signal_connect(confirmation, "toggled", G_CALLBACK(update_buttons), NULL);
    g_signal_connect(next, "clicked", G_CALLBACK(advance), NULL);
    g_signal_connect(back, "clicked", G_CALLBACK(previous), NULL);
    g_signal_connect(window, "delete-event", G_CALLBACK(gtk_true), NULL);
    g_signal_connect(window, "key-press-event", G_CALLBACK(key_pressed), NULL);
    char *cmdline = NULL;
    if (g_file_get_contents("/proc/cmdline", &cmdline, NULL, NULL))
        automatic = strstr(cmdline, "BUTAKE_AUTO=1") != NULL;
    g_free(cmdline);
    gtk_widget_show_all(window);
    load_disks();
    /* Automático solo si hay UN disco interno en total (montado o no); con más, siempre se pregunta. */
    char *internos = NULL;
    int total = 0;
    if (g_spawn_command_line_sync(DISK_TOOL " internos", &internos, NULL, NULL, NULL) && internos)
        total = atoi(internos);
    g_free(internos);
    if (automatic && disk_count == 1 && total == 1)
        start_countdown(6);
    else
        show_page(0);
    gtk_main();
    return 0;
}
