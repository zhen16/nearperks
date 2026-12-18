package com.nearperks.service;

import com.nearperks.dto.Result;
import com.nearperks.entity.Shop;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
public interface IShopService extends IService<Shop> {

    Result queryById(Long id);

    Result queryById(Long id, java.util.List<String> path);

    Result create(Shop shop);

    Result update(Shop shop);
}
