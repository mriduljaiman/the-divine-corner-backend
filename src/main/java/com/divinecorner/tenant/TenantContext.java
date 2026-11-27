package com.divinecorner.tenant;

/**
 * Which shop the current request belongs to.
 *
 * Today there is exactly one shop, so this always answers {@link #DEFAULT_SHOP_ID}. New tables store a
 * {@code shop_id} column filled from here, so going multi-tenant later only needs this class to read the
 * shop from the request (JWT claim / sub-domain, set by a filter into a ThreadLocal) plus a backfill of
 * the older tables; nothing in the new tables has to move.
 */
public final class TenantContext {

    public static final String DEFAULT_SHOP_ID = "default";

    private TenantContext() {
    }

    public static String currentShopId() {
        return DEFAULT_SHOP_ID;
    }
}
