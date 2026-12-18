package com.nearperks.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.nearperks.dto.Result;
import com.nearperks.activity.ActivityCache;
import com.nearperks.entity.Voucher;
import com.nearperks.mapper.VoucherMapper;
import com.nearperks.entity.SeckillVoucher;
import com.nearperks.service.ISeckillVoucherService;
import com.nearperks.service.IVoucherService;
import com.nearperks.utils.RedisConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.annotation.Resource;
import java.util.List;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class VoucherServiceImpl extends ServiceImpl<VoucherMapper, Voucher> implements IVoucherService {

    @Resource
    private ISeckillVoucherService seckillVoucherService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private ActivityCache activityCache;

    @Override
    public Result queryVoucherOfShop(Long shopId) {
        // 查询优惠券信息
        List<Voucher> vouchers = getBaseMapper().queryVoucherOfShop(shopId);
        // 返回结果
        return Result.ok(vouchers);
    }

    @Override
    @Transactional
    public void addSeckillVoucher(Voucher voucher) {
        // 保存优惠券
        if (voucher.getStock() == null || voucher.getStock() <= 0 || voucher.getBeginTime() == null
                || voucher.getEndTime() == null || !voucher.getEndTime().isAfter(voucher.getBeginTime())) {
            throw new IllegalArgumentException("Invalid stock or activity window");
        }
        voucher.setType(1);
        if (!save(voucher)) throw new IllegalStateException("Voucher insert failed");
        // 保存秒杀信息
        SeckillVoucher seckillVoucher = new SeckillVoucher();
        seckillVoucher.setVoucherId(voucher.getId());
        seckillVoucher.setStock(voucher.getStock());
        seckillVoucher.setBeginTime(voucher.getBeginTime());
        seckillVoucher.setEndTime(voucher.getEndTime());
        if (!seckillVoucherService.save(seckillVoucher)) throw new IllegalStateException("Stock insert failed");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                stringRedisTemplate.opsForValue().setIfAbsent(
                        RedisConstants.SECKILL_STOCK_KEY + voucher.getId(), voucher.getStock().toString());
                activityCache.invalidate(voucher.getId());
            }
        });
    }
}
