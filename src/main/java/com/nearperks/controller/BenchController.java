package com.nearperks.controller;

import com.nearperks.service.impl.ShopServiceImpl;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Profile("bench")
@RestController
public class BenchController {
    private final ShopServiceImpl shops;
    public BenchController(ShopServiceImpl shops) {
        this.shops = shops;
    }

    @GetMapping("/bench/loads")
    public long loads() {
        return shops.getDbLoads();
    }
}
