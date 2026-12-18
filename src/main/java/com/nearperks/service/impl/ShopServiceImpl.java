package com.nearperks.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.nearperks.cache.ShopInvalidation;
import com.nearperks.dto.Result;
import com.nearperks.entity.Shop;
import com.nearperks.mapper.ShopMapper;
import com.nearperks.service.IShopService;
import com.nearperks.utils.CacheClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {
    private final java.util.concurrent.atomic.LongAdder dbLoads = new java.util.concurrent.atomic.LongAdder();

    public long getDbLoads() {
        return dbLoads.sum();
    }

    private final CacheClient cache;
    private final ShopInvalidation invalidation;

    public ShopServiceImpl(CacheClient cache, ShopInvalidation invalidation) {
        this.cache = cache;
        this.invalidation = invalidation;
    }

    @Override
    public Result queryById(Long id) {
        return queryById(id, null);
    }

    @Override
    public Result queryById(Long id, java.util.List<String> path) {
        try {
            Shop shop = cache.getShop(id, key -> {
                Shop result = getById(key);
                dbLoads.increment();
                return result;
            }, path);
            return shop == null ? Result.fail("店铺不存在！") : Result.ok(shop);
        } catch (CacheClient.BusyException e) {
            return Result.fail("商铺信息加载中，请稍后重试");
        }
    }

    @Override
    @Transactional
    public Result create(Shop shop) {
        if (!save(shop)) {
            return Result.fail("新增商铺失败");
        }
        invalidation.afterCommit(shop.getId());
        return Result.ok(shop.getId());
    }

    @Override
    @Transactional
    public Result update(Shop shop) {
        Long id = shop.getId();
        if (id == null) {
            return Result.fail("店铺id不能为空");
        }
        if (!updateById(shop)) {
            return Result.fail("商铺不存在或更新失败");
        }
        invalidation.afterCommit(id);
        return Result.ok();
    }
}
