package com.tiendaposs.security;

import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;

/** Listener JPA de User, Role y Tenant: cualquier cambio guardado vacía el caché de sesiones. */
public class AuthCacheEvictor {

    @PostPersist
    @PostUpdate
    @PostRemove
    public void changed(Object entity) {
        AuthCache.evictAll();
    }
}
