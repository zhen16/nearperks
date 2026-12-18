package com.nearperks.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.nearperks.dto.Result;
import com.nearperks.dto.UserDTO;
import com.nearperks.entity.SeckillVoucher;
import com.nearperks.entity.VoucherOrder;
import com.nearperks.mapper.VoucherOrderMapper;
import com.nearperks.order.OrderRedis;
import com.nearperks.order.OrderTransaction;
import com.nearperks.order.Reservation;
import com.nearperks.activity.ActivityCache;
import com.nearperks.activity.UserRateLimiter;
import com.nearperks.service.IVoucherOrderService;
import com.nearperks.utils.RedisIdWorker;
import com.nearperks.utils.UserHolder;
import org.springframework.stereotype.Service;

import java.util.Collections;

@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder>
        implements IVoucherOrderService {
    private final ActivityCache vouchers;
    private final UserRateLimiter limiter;
    private final RedisIdWorker ids;
    private final OrderRedis redis;
    private final OrderTransaction transaction;

    public VoucherOrderServiceImpl(ActivityCache vouchers, RedisIdWorker ids,
                                   OrderRedis redis, OrderTransaction transaction, UserRateLimiter limiter) {
        this.limiter = limiter;
        this.vouchers = vouchers;
        this.ids = ids;
        this.redis = redis;
        this.transaction = transaction;
    }

    @Override
    public Result seckillVoucher(Long voucherId) {
        UserDTO user = UserHolder.getUser();
        if (user == null) return Result.fail("请先登录");
        limiter.check(user.getId());
        SeckillVoucher voucher = vouchers.getById(voucherId);
        if (voucher == null || voucher.getBeginTime() == null || voucher.getEndTime() == null) {
            return Result.fail("秒杀活动不存在或时间未配置");
        }
        String result = redis.reserve(voucher, user.getId(), ids.nextId("order"));
        if ("EARLY".equals(result)) return Result.fail("秒杀尚未开始");
        if ("ENDED".equals(result)) return Result.fail("秒杀已结束");
        if ("EMPTY".equals(result)) return Result.fail("库存不足");
        if (result == null || !result.matches("[0-9]+")) return Result.fail("暂时无法下单，请稍后重试");
        return Result.ok(result);
    }

    @Override
    public Result queryOrder(Long orderId) {
        UserDTO user = UserHolder.getUser();
        if (user == null) return Result.fail("请先登录");
        Reservation r = redis.find(orderId);
        if (r != null && r.getUserId() != user.getId().longValue()) return Result.fail("订单不存在");
        String state = r == null ? null : r.getStatus();
        if (state == null || "PENDING".equals(state)) {
            String committed = transaction.status(orderId, user.getId());
            if (committed != null) state = committed;
        }
        return state == null ? Result.fail("订单不存在") : Result.ok(Collections.singletonMap("status", state));
    }
}
