package fr.vorace.mobs;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.util.Vector;

import java.lang.reflect.Method;

/**
 * (1.17.0) Ce que les mobs disent au mod client de Vorace (Vorace 1.29.0 et plus) : le mob a une cible (ses yeux luisent
 * doucement chez les joueurs qui ont le mod), et les zones de ses attaques, que le mod dessine au sol, nettes, en pixels.
 * Lu par réflexion : avec un Vorace plus ancien, rien ne change (les particules restent).
 */
final class ModMobs {

    private ModMobs() {}

    private static Method aggro, signal, fin;
    private static boolean lu;

    private static void lire() {
        if (lu) return;
        lu = true;
        try {
            Class<?> api = Class.forName("fr.vorace.api.VoraceAPI");
            aggro = api.getMethod("aggroModele", Entity.class, boolean.class);
            signal = api.getMethod("signalMob", int.class, Location.class, String.class, Vector.class, double.class, double.class, int.class,
                int.class, int.class);
            fin = api.getMethod("finSignalMob", int.class, boolean.class);
        } catch (Throwable e) {
            aggro = signal = fin = null;
        }
    }

    /** Le mob prend ({@code oui}) ou lâche sa cible. */
    static void aggro(Entity mob, boolean oui) {
        lire();
        if (aggro == null || mob == null) return;
        try {
            aggro.invoke(null, mob, oui);
        } catch (Throwable ignore) { /* Vorace absent ou arrêté */ }
    }

    /**
     * Zone annoncée au sol (voir VoraceAPI.signalMob) : son numéro, positif si tous les joueurs proches la voient dessinée
     * par leur mod (plus besoin des particules), négatif si certains ne la voient pas, 0 si personne.
     */
    static int signal(int id, Location centre, String forme, Vector dir, double rayon, double largeur, int couleur, int dureeTics, int ecouleTics) {
        lire();
        if (signal == null || centre == null) return 0;
        try {
            return (Integer) signal.invoke(null, id, centre, forme, dir, rayon, largeur, couleur, dureeTics, ecouleTics);
        } catch (Throwable e) {
            return 0;
        }
    }

    /** Fin d'une zone annoncée : le coup tombe ({@code frappe}), ou l'attaque est annulée. */
    static void fin(int id, boolean frappe) {
        lire();
        if (fin == null || id == 0) return;
        try {
            fin.invoke(null, id, frappe);
        } catch (Throwable ignore) { /* Vorace absent ou arrêté */ }
    }
}
