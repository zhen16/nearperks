package com.nearperks.controller;

import com.nearperks.dto.Result;
import com.nearperks.activity.UserRateLimiter;
import org.springframework.http.HttpStatus;
import com.nearperks.service.IVoucherOrderService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/voucher-order")
public class VoucherOrderController {
    private final IVoucherOrderService orders;

    public VoucherOrderController(IVoucherOrderService orders) {
        this.orders = orders;
    }

    @PostMapping("/seckill/{id}")
    public Result seckillVoucher(@PathVariable("id") Long voucherId) {
        return orders.seckillVoucher(voucherId);
    }

    @ExceptionHandler(UserRateLimiter.TooManyRequests.class)
    @ResponseStatus(HttpStatus.TOO_MANY_REQUESTS)
    public Result rateLimited() {
        return Result.fail("请求过于频繁，请稍后重试");
    }

    @GetMapping("/{orderId}")
    public Result queryOrder(@PathVariable("orderId") Long orderId) {
        return orders.queryOrder(orderId);
    }
}
