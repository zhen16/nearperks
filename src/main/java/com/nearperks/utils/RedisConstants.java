package com.nearperks.utils;

public class RedisConstants {
    public static final String LOGIN_CODE_KEY = "np:login:code:";
    public static final Long LOGIN_CODE_TTL = 2L;
    public static final String LOGIN_USER_KEY = "np:login:token:";
    public static final Long LOGIN_USER_TTL = 30L;


    public static final String CACHE_SHOP_KEY = "np:cache:shop:";
    public static final String CACHE_SHOP_TYPE_KEY = "np:cache:shopType";

    public static final String LOCK_SHOP_KEY = "np:lock:shop:";
    public static final Long LOCK_SHOP_TTL = 10L;

    public static final String SECKILL_STOCK_KEY = "np:seckill:stock:";
    public static final String SHOP_GEO_KEY = "np:shop:geo:";
}
