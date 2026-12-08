package com.tiendaposs.security;

import com.tiendaposs.tenant.Tenant;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lo que el filtro de sesión necesita de cada usuario (permisos, versión del token y su tienda), guardado 5 minutos.
 * Sin esto cada petición, incluidos los refrescos automáticos de las pantallas, hacía 2 a 4 consultas a la base solo
 * para saber quién es. Se vacía al guardar un usuario, rol o tienda (AuthCacheEvictor) y después de cualquier cambio
 * en usuarios, roles, sesiones, suscripción, copias o la plataforma (JwtAuthenticationFilter), así que desactivar a
 * alguien o quitarle un permiso aplica en la siguiente petición. Con varias instancias del servidor, en las demás
 * tarda hasta 5 minutos (hoy hay una sola). Cargar un usuario trae sus roles y permisos: decenas de filas por consulta.
 */
public final class AuthCache {

    static final long TTL_MS = 300_000;
    private static final int MAX_ENTRIES = 5_000;

    record Entry(int tokenVersion, boolean active, AuthUser principal, Tenant tenant, long expiresAt) {
    }

    private static final Map<Long, Entry> BY_USER = new ConcurrentHashMap<>();

    private AuthCache() {
    }

    static Entry get(Long userId) {
        Entry e = BY_USER.get(userId);
        if (e == null) return null;
        if (e.expiresAt() < System.currentTimeMillis()) {
            BY_USER.remove(userId, e);
            return null;
        }
        return e;
    }

    static void put(Long userId, Entry e) {
        if (BY_USER.size() >= MAX_ENTRIES) BY_USER.clear();
        BY_USER.put(userId, e);
    }

    /** Vaciar todo: los cambios de usuarios, roles y tiendas son raros, así que no vale la pena afinar más. */
    public static void evictAll() {
        BY_USER.clear();
    }
}
