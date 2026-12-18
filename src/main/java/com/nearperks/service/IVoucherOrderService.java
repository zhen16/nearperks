package com.nearperks.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.nearperks.dto.Result;
import com.nearperks.entity.VoucherOrder;

public interface IVoucherOrderService extends IService<VoucherOrder> {
    Result seckillVoucher(Long voucherId);
    Result queryOrder(Long orderId);
}
