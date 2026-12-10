package com.killerprotocol.gateway.filter;

import java.util.List;
import java.util.Locale;

import com.killerprotocol.gateway.config.RutasBlancasProperties;

public final class LimiteRutas {

    private final List<String> rutasCerradas;

    public LimiteRutas(List<String> rutasCerradas) {
        this.rutasCerradas = rutasCerradas.stream()
                .map(LimiteRutas::normalizarRuta)
                .filter(ruta -> ruta != null && !ruta.isEmpty())
                .toList();
    }

    public boolean esCerrada(String rutaCruda) {
        String ruta = normalizarRuta(rutaCruda);
        if (ruta == null) {
            return false;
        }
        return rutasCerradas.stream().anyMatch(patron -> coincide(ruta, patron));
    }

    static String normalizarRuta(String rutaCruda) {
        if (rutaCruda == null) {
            return "";
        }
        if (rutaCruda.contains("..")) {
            return null;
        }

        StringBuilder normalizada = new StringBuilder(rutaCruda.length());
        for (String segmento : rutaCruda.toLowerCase(Locale.ROOT).split("/")) {
            String limpio = segmento.split(";", 2)[0];
            if (limpio.isEmpty() || ".".equals(limpio)) {
                continue;
            }
            normalizada.append('/').append(limpio);
        }
        return normalizada.isEmpty() ? "/" : normalizada.toString();
    }

    private static boolean coincide(String ruta, String patron) {
        if (patron.endsWith("/**")) {
            String prefijo = patron.substring(0, patron.length() - 3);
            return ruta.equals(prefijo) || ruta.startsWith(prefijo + "/");
        }
        return ruta.equals(patron);
    }

    public static boolean dentroDeListaBlanca(String rutaCruda, RutasBlancasProperties rutasBlancas) {
        String ruta = normalizarRuta(rutaCruda);
        if (ruta == null) {
            return false;
        }
        for (String patron : rutasBlancas.rutas()) {
            if (coincide(ruta, normalizarRuta(patron))) {
                return true;
            }
        }
        return false;
    }
}
