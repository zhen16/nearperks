package com.nearperks.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.nearperks.dto.Result;
import com.nearperks.entity.Shop;
import com.nearperks.entity.ShopType;
import com.nearperks.mapper.ShopTypeMapper;
import com.nearperks.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.nearperks.utils.RedisConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IShopTypeService typeService;

    @Override
    public Result queryTypeList() {
        String key = RedisConstants.CACHE_SHOP_TYPE_KEY;
        // 从Redis查询商铺缓存
        String shopTypeListJson = stringRedisTemplate.opsForValue().get(key);
        // 判断是否存在
        if (StrUtil.isNotBlank(shopTypeListJson)) {
            // 存在 直接返回
            Map<String, Object> map = JSONUtil.toBean(shopTypeListJson, Map.class);
            return Result.ok(map.get("shopTypes"));
        }
        // 不存在 根据id查询数据库
        List<ShopType> typeList = typeService.query().orderByAsc("sort").list();
        // 不存在 返回错误
        if (typeList == null) {
            return Result.fail("店铺类型不存在！");
        }
        // 存在 写入redis
        Map<String, Object> typeMap = new HashMap<>();
        typeMap.put("shopTypes", typeList);
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(typeMap));
        // 返回
        return Result.ok(typeList);
    }
}
