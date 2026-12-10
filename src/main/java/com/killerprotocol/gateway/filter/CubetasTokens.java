package com.killerprotocol.gateway.filter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.killerprotocol.gateway.config.RateLimitProperties;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.local.LocalBucketBuilder;

public class CubetasTokens {

    private final Map<String, Bucket> generales = new ConcurrentHashMap<>();
    private final Map<String, Bucket> auth = new ConcurrentHashMap<>();
    private final AtomicLong ultimaLimpieza = new AtomicLong(System.nanoTime());

    private final Bandwidth limiteGeneral;
    private final Bandwidth limiteAuth;
    private final int maxClaves;
    private final long intervaloLimpiezaNanos;

    public CubetasTokens(RateLimitProperties propiedades) {
        this.limiteGeneral = Bandwidth.simple(propiedades.solicitudesGeneral(), propiedades.ventana());
        this.limiteAuth = Bandwidth.simple(propiedades.solicitudesAuth(), propiedades.ventana());
        this.maxClaves = Math.max(1, propiedades.maxClaves());
        this.intervaloLimpiezaNanos = propiedades.limpieza().toNanos();
    }

    public Bucket para(String clave, boolean rutaCerrada) {
        Map<String, Bucket> cubetas = rutaCerrada ? auth : generales;
        Bandwidth limite = rutaCerrada ? limiteAuth : limiteGeneral;
        limpiarSiProcede();
        return cubetas.computeIfAbsent(clave, k -> new LocalBucketBuilder().addLimit(limite).build());
    }

    public void limpiarSiProcede() {
        long ahora = System.nanoTime();
        long anterior = ultimaLimpieza.get();
        boolean venceTiempo = ahora - anterior >= intervaloLimpiezaNanos;
        boolean desbordaMemoria = generales.size() + auth.size() > maxClaves;
        if (!venceTiempo && !desbordaMemoria) {
            return;
        }
        if (!ultimaLimpieza.compareAndSet(anterior, ahora)) {
            return;
        }
        purgar(generales);
        purgar(auth);
    }

    private void purgar(Map<String, Bucket> cubetas) {
        List<String> candidatas = new ArrayList<>(cubetas.keySet());
        if (candidatas.size() <= maxClaves) {
            return;
        }
        candidatas.sort(Comparator.naturalOrder());
        for (int i = 0; i < candidatas.size() - maxClaves; i++) {
            cubetas.remove(candidatas.get(i));
        }
    }

    int clavesActivas() {
        return generales.size() + auth.size();
    }
}
