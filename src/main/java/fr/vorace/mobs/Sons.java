package fr.vorace.mobs;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Sons des mobs (section {@code sons:} d'un mob, mobs/*.yml). Les sons sont des clés du resource pack
 * ({@code babel:monstre.squelette_pas_d_os}) ou des sons de Minecraft ({@code minecraft:entity.skeleton.step}) ;
 * le volume et la portée de base sont dans le sounds.json du pack.
 * <pre>
 * sons:
 *   apparition: babel:...                              # chaque apparition
 *   paroi: babel:decor.paroi_qui_s_ouvre_apparition    # sortie d'une paroi (remplace le son de la fissure)
 *   releve: babel:monstre.squelette_os_qui_se_rassemblent_releve   # relevé à un tas d'os
 *   reveil: babel:decor.tas_d_os_casse                 # vague cachée qui sort (son du premier mob de la vague)
 *   touche: babel:monstre.squelette_garde_brisee        # coup reçu (au plus un toutes les 0,5 s)
 *   mort: babel:monstre.squelette_effondrement_mort
 *   pas: {son: babel:monstre.squelette_pas_d_os, tous-les: 9}   # en marchant, tous les 9 tics
 *   boucles:                                          # rejoués à la fin tant qu'un joueur est à moins de 24 blocs
 *     - {son: babel:monstre.cierge_errant_cire_et_flamme, duree: 80}
 *     - {son: babel:monstre.os_violon_violon_desaccorde, duree: 200, quand: combat}   # toujours, combat, calme, ou une action
 *   attaques:                                         # id de l'attaque (combat.attaques)
 *     coup_de_massue: {signal: babel:..., coup: babel:..., second-coup: babel:...}
 *   phases: [babel:..., babel:...]                    # changement de phase 1, 2...
 *   actions: {manger: babel:monstre.goule_mange_un_corps}       # début d'une action
 *   bestiaire: {sceau: babel:..., contre-paroi: babel:...}      # comportements du bestiaire (à la place du son du jeu) :
 *     # parade, partie-coupee, appel, contre-paroi, sceau, glane, troc, offrande, se-rend, sort-de-l-eau, lanterne-posee,
 *     # satellite-touche, tete-eclate, lanterne-felee, recomposition, piece-cassee, vu, repousse, mange (toutes les 4 s)
 *   garde: babel:...  garde-brisee: babel:...          # coup gardé de face, garde brisée
 *   arrive: babel:...  eclair: babel:...               # crâne arrivé au tas d'os, éclair à la mort (phalènes)
 *   evenements:                                       # événements du bestiaire (clés avec des points : en liste)
 *     - {cle: e1.sceau_recolle, son: babel:monstre.sauteur_scelle_sceau_recolle}
 * </pre>
 * Chaque son s'écrit seul, en liste (un tiré au hasard) ou en détail :
 * {@code {son: babel:..., volume: 1, pitch: 1, pitch-hasard: 0.08, categorie: hostile}}.
 */
public final class Sons implements Listener {

    /** Un son à jouer : clé, catégorie, volume, pitch et écart de pitch au hasard. */
    public record Son(String cle, SoundCategory categorie, float volume, float pitch, float hasard) {}

    /** Boucle d'un mob : sons, durée (tics) et condition (toujours, combat, calme, ou le nom d'une action). */
    public record Boucle(List<Son> sons, int duree, String quand) {}

    /** Sons d'un mob. {@code moments} : apparition, touche, mort, pas, attaque.&lt;id&gt;.signal, phase.&lt;n&gt;... */
    public record SonsMob(Map<String, List<Son>> moments, int pasTous, List<Boucle> boucles) {
        List<Son> de(String moment) { return moments.get(moment); }
    }

    static final double PORTEE = 24;

    private final VoraceMob plugin;
    private final Random hasard = new Random();
    private Map<String, SonsMob> sons = Map.of();
    private final Map<UUID, Etat> etats = new HashMap<>();

    /** Suivi des sons d'un mob en jeu : prochaine boucle, dernier pas, dernière position. */
    private static final class Etat {
        final long[] prochaineBoucle = new long[8];
        long prochainPas, dernierTouche;
        double x = Double.NaN, z;
    }

    Sons(VoraceMob plugin) { this.plugin = plugin; }

    // ================================================================== lecture

    /** Relit les sons de tous les mobs (appelé par {@link Mobs#charger()}). */
    void charger(Map<String, ConfigurationSection> sections, List<String> problemes) {
        Map<String, SonsMob> res = new LinkedHashMap<>();
        for (Map.Entry<String, ConfigurationSection> e : sections.entrySet()) {
            ConfigurationSection s = e.getValue().getConfigurationSection("sons");
            if (s == null) continue;
            SonsMob m = lire(e.getKey(), s, problemes);
            if (m != null) res.put(e.getKey().toLowerCase(Locale.ROOT), m);
        }
        sons = res;
        etats.clear();
        if (!res.isEmpty()) plugin.getLogger().info("Sons : " + res.size() + " mob(s) avec des sons");
    }

    static SonsMob lire(String id, ConfigurationSection s, List<String> problemes) {
        Map<String, List<Son>> m = new LinkedHashMap<>();
        for (String cle : List.of("apparition", "paroi", "releve", "reveil", "touche", "mort", "garde", "garde-brisee", "arrive", "eclair")) mettre(m, cle, lireSons(s.get(cle), id + "." + cle, problemes));
        int pasTous = 10;
        Object pas = s.get("pas");
        if (pas instanceof ConfigurationSection ps) {
            pasTous = Math.max(2, ps.getInt("tous-les", 10));
            mettre(m, "pas", lireSons(ps.get("son"), id + ".pas", problemes));
        } else mettre(m, "pas", lireSons(pas, id + ".pas", problemes));
        ConfigurationSection at = s.getConfigurationSection("attaques");
        if (at != null) for (String a : at.getKeys(false)) {
            ConfigurationSection x = at.getConfigurationSection(a);
            if (x == null) { mettre(m, "attaque." + a + ".coup", lireSons(at.get(a), id + ".attaques." + a, problemes)); continue; }
            for (String moment : List.of("signal", "coup", "second-coup"))
                mettre(m, "attaque." + a.toLowerCase(Locale.ROOT) + "." + moment, lireSons(x.get(moment), id + ".attaques." + a + "." + moment, problemes));
        }
        List<?> ph = s.getList("phases");
        if (ph != null) for (int k = 0; k < ph.size(); k++) mettre(m, "phase." + (k + 1), lireSons(ph.get(k), id + ".phases[" + k + "]", problemes));
        ConfigurationSection be = s.getConfigurationSection("bestiaire");
        if (be != null) for (String b : be.getKeys(false)) mettre(m, "bestiaire." + b.toLowerCase(Locale.ROOT), lireSons(be.get(b), id + ".bestiaire." + b, problemes));
        ConfigurationSection ac = s.getConfigurationSection("actions");
        if (ac != null) for (String a : ac.getKeys(false)) mettre(m, "action." + a.toLowerCase(Locale.ROOT), lireSons(ac.get(a), id + ".actions." + a, problemes));
        for (Map<?, ?> ev : s.getMapList("evenements")) {
            Object cle = ev.get("cle");
            if (cle == null) { problemes.add("sons de " + id + " : événement sans « cle »"); continue; }
            mettre(m, "evenement." + cle.toString().trim().toLowerCase(Locale.ROOT), lireSons(ev.get("son"), id + ".evenements." + cle, problemes));
        }
        List<Boucle> boucles = new ArrayList<>();
        for (Map<?, ?> b : s.getMapList("boucles")) {
            List<Son> l = lireSons(b.get("son"), id + ".boucles", problemes);
            int duree = b.get("duree") instanceof Number n ? n.intValue() : 0;
            if (l.isEmpty()) continue;
            if (duree < 10) { problemes.add("sons de " + id + " : boucle sans « duree » (tics, 10 au moins)"); continue; }
            String quand = b.get("quand") == null ? "toujours" : b.get("quand").toString().toLowerCase(Locale.ROOT);
            if (boucles.size() < 8) boucles.add(new Boucle(l, duree, quand));
        }
        if (m.isEmpty() && boucles.isEmpty()) return null;
        return new SonsMob(Map.copyOf(m), pasTous, List.copyOf(boucles));
    }

    private static void mettre(Map<String, List<Son>> m, String cle, List<Son> l) {
        if (!l.isEmpty()) m.put(cle, l);
    }

    /** Un son, une liste de sons ou un son détaillé. */
    static List<Son> lireSons(Object o, String ou, List<String> problemes) {
        List<Son> l = new ArrayList<>();
        if (o == null) return l;
        if (o instanceof List<?> liste) {
            for (Object x : liste) l.addAll(lireSons(x, ou, problemes));
            return l;
        }
        if (o instanceof ConfigurationSection c) {
            Son s = son(c.getString("son"), c.getString("categorie"), c.getDouble("volume", 1), c.getDouble("pitch", 1),
                c.getDouble("pitch-hasard", 0.08), ou, problemes);
            if (s != null) l.add(s);
            return l;
        }
        if (o instanceof Map<?, ?> c) {
            Son s = son(texte(c.get("son")), texte(c.get("categorie")), nombre(c.get("volume"), 1), nombre(c.get("pitch"), 1),
                nombre(c.get("pitch-hasard"), 0.08), ou, problemes);
            if (s != null) l.add(s);
            return l;
        }
        Son s = son(o.toString(), null, 1, 1, 0.08, ou, problemes);
        if (s != null) l.add(s);
        return l;
    }

    private static String texte(Object o) { return o == null ? null : o.toString(); }
    private static double nombre(Object o, double defaut) { return o instanceof Number n ? n.doubleValue() : defaut; }

    private static Son son(String cle, String categorie, double volume, double pitch, double ecart, String ou, List<String> problemes) {
        if (cle == null || cle.isBlank()) { problemes.add("sons : " + ou + " sans son"); return null; }
        cle = cle.trim().toLowerCase(Locale.ROOT);
        if (!cle.matches("[a-z0-9_.-]+(:[a-z0-9_./-]+)?")) { problemes.add("sons : " + ou + " : clé de son invalide « " + cle + " »"); return null; }
        SoundCategory cat = SoundCategory.HOSTILE;
        if (categorie != null) {
            try { cat = SoundCategory.valueOf(categorie.trim().toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException e) { problemes.add("sons : " + ou + " : catégorie inconnue « " + categorie + " »"); }
        }
        return new Son(cle, cat, (float) Math.max(0, volume), (float) Math.max(0.5, Math.min(2, pitch)), (float) Math.max(0, Math.min(0.5, ecart)));
    }

    // ================================================================== jeu

    public SonsMob de(String mob) { return mob == null ? null : sons.get(mob.toLowerCase(Locale.ROOT)); }
    public int taille() { return sons.size(); }

    /** Joue un son au hasard de la liste, à cet endroit (entendu de tous ceux qui sont à portée). */
    void jouer(List<Son> l, Location ou) {
        if (l == null || l.isEmpty() || ou == null || ou.getWorld() == null) return;
        Son s = l.size() == 1 ? l.get(0) : l.get(hasard.nextInt(l.size()));
        float pitch = s.pitch() + (s.hasard() > 0 ? (hasard.nextFloat() * 2 - 1) * s.hasard() : 0);
        try { ou.getWorld().playSound(ou, s.cle(), s.categorie(), s.volume(), Math.max(0.5f, Math.min(2f, pitch))); }
        catch (RuntimeException ignore) { }
    }

    /** Joue le son de ce moment du mob, s'il en a un. Vrai si un son a été joué. */
    boolean moment(Mobs.Suivi s, String moment) {
        if (s == null) return false;
        SonsMob m = de(s.d.id());
        if (m == null) return false;
        List<Son> l = m.de(moment);
        if (l == null) return false;
        jouer(l, s.e.getLocation().add(0, 1, 0));
        return true;
    }

    /** Vrai si le mob a un son pour ce moment. */
    boolean a(Mobs.Suivi s, String moment) {
        SonsMob m = s == null ? null : de(s.d.id());
        return m != null && m.de(moment) != null;
    }

    /** Comme {@link #moment}, joué à cet endroit (le son d'un comportement du bestiaire, à la place du son du jeu). */
    /** (1.17.1) Le mob a-t-il un son pour ce moment d'attaque ({@code signal}, {@code coup}...) ? */
    boolean aAttaque(Mobs.Suivi s, Competence c, String quand) {
        if (s == null || c == null || c.id() == null) return false;
        SonsMob m = de(s.d.id());
        List<Son> l = m == null ? null : m.de("attaque." + c.id().toLowerCase(Locale.ROOT) + "." + quand);
        return l != null && !l.isEmpty();
    }

    boolean momentA(Mobs.Suivi s, String moment, Location ou) {
        if (s == null) return false;
        SonsMob m = de(s.d.id());
        List<Son> l = m == null ? null : m.de(moment);
        if (l == null) return false;
        jouer(l, ou);
        return true;
    }

    void apparition(Mobs.Suivi s) { moment(s, "apparition"); }

    /** Son de ce moment pour un type de mob, joué à cet endroit (vague cachée qui sort). Vrai si un son a été joué. */
    boolean momentMob(String mob, String moment, Location ou) {
        SonsMob m = de(mob);
        List<Son> l = m == null ? null : m.de(moment);
        if (l == null) return false;
        jouer(l, ou);
        return true;
    }
    void mort(Mobs.Suivi s) { moment(s, "mort"); }
    void phase(Mobs.Suivi s, int phase) { moment(s, "phase." + phase); }

    /** Attaque : « signal » (elle s'annonce), « coup » (elle frappe), « second-coup ». */
    void attaque(Mobs.Suivi s, Competence c, String quand) {
        if (c != null && c.id() != null) moment(s, "attaque." + c.id().toLowerCase(Locale.ROOT) + "." + quand);
    }

    /** Coup reçu : au plus un son toutes les 10 tics par mob. */
    void touche(Mobs.Suivi s) {
        if (s == null || de(s.d.id()) == null) return;
        Etat e = etats.computeIfAbsent(s.e.getUniqueId(), u -> new Etat());
        long t = Bukkit.getCurrentTick();
        if (t - e.dernierTouche < 10) return;
        e.dernierTouche = t;
        moment(s, "touche");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void action(VoraceMobActionEvent ev) {
        if (ev.getNouvelle() == null) return;
        Mobs.Suivi s = plugin.mobs() == null ? null : plugin.mobs().suivi(ev.getEntite());
        moment(s, "action." + ev.getNouvelle().toLowerCase(Locale.ROOT));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void evenement(VoraceMobEvenementEvent ev) {
        if (ev.getMob() == null || ev.getEvenement() == null) return;
        SonsMob m = de(ev.getMob());
        if (m == null) return;
        List<Son> l = m.de("evenement." + ev.getEvenement().toLowerCase(Locale.ROOT));
        if (l == null) return;
        Entity e = ev.getEntite();
        Location ou = e != null && e.isValid() ? e.getLocation().add(0, 1, 0) : ev.getJoueur() == null ? null : ev.getJoueur().getLocation();
        jouer(l, ou);
    }

    /** Pas et boucles : appelé tous les 2 tics par {@link Mobs}. */
    void tic(Iterable<Mobs.Suivi> suivis, long t) {
        if (sons.isEmpty()) return;
        for (Mobs.Suivi s : suivis) {
            SonsMob m = de(s.d.id());
            if (m == null || !s.e.isValid()) continue;
            Location l = s.e.getLocation();
            Etat e = etats.computeIfAbsent(s.e.getUniqueId(), u -> new Etat());
            boolean proche = joueurProche(l);
            double pas = Double.isNaN(e.x) ? 0 : Math.hypot(l.getX() - e.x, l.getZ() - e.z);
            e.x = l.getX();
            e.z = l.getZ();
            if (!proche) continue;
            List<Son> lp = m.de("pas");
            if (lp != null && pas > 0.06 && pas < 4 && t >= e.prochainPas) {
                e.prochainPas = t + m.pasTous();
                jouer(lp, l);
            }
            for (int k = 0; k < m.boucles().size(); k++) {
                Boucle b = m.boucles().get(k);
                if (!condition(s, b.quand()) || t < e.prochaineBoucle[k]) continue;
                e.prochaineBoucle[k] = t + b.duree();
                jouer(b.sons(), l.clone().add(0, 1, 0));
            }
        }
        if (t % 200 == 0) etats.keySet().removeIf(u -> Bukkit.getEntity(u) == null);
    }

    private static boolean condition(Mobs.Suivi s, String quand) {
        boolean combat = s.ia != null && s.ia.engage;
        return switch (quand) {
            case "toujours" -> true;
            case "combat" -> combat;
            case "calme" -> !combat;
            default -> s.c.action().name().equalsIgnoreCase(quand);
        };
    }

    private static boolean joueurProche(Location l) {
        World w = l.getWorld();
        if (w == null) return false;
        for (Player p : w.getPlayers()) {
            if (p.getGameMode() == GameMode.SPECTATOR) continue;
            if (p.getLocation().distanceSquared(l) < PORTEE * PORTEE) return true;
        }
        return false;
    }
}
