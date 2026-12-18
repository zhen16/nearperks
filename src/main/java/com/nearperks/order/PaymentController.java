package com.nearperks.order;

import com.nearperks.dto.Result;
import com.nearperks.utils.UserHolder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/voucher-order")
public class PaymentController {
    private final PaymentService payments;

    public PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @PostMapping("/{id}/pay")
    public Result pay(@PathVariable("id") long id) {
        if (UserHolder.getUser() == null) return Result.fail("请先登录");
        return payments.change(id, UserHolder.getUser().getId(), true);
    }

    @PostMapping("/{id}/cancel")
    public Result cancel(@PathVariable("id") long id) {
        if (UserHolder.getUser() == null) return Result.fail("请先登录");
        return payments.change(id, UserHolder.getUser().getId(), false);
    }
}
