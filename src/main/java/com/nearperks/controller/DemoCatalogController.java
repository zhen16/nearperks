package com.nearperks.controller;

import com.nearperks.dto.Result;
import com.nearperks.entity.Voucher;
import com.nearperks.service.IVoucherService;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The demo catalog is independent of the fixed shop and voucher used in benchmarks. */
@Profile("demo")
@RestController
public class DemoCatalogController {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Store[] STORES = {
        new Store(201, "云间咖啡", "咖啡", "湖滨", "湖滨路 36 号", "08:00–21:30", 32, 48,
                "手冲咖啡任选券", 1290, 3000, 60),
        new Store(202, "麦田面包房", "烘焙", "武林", "体育场路 68 号", "07:30–20:00", 26, 47,
                "可颂与鲜奶早餐券", 990, 2200, 48),
        new Store(203, "山野炭火烤肉", "烧烤", "运河", "小河路 76 号", "11:00–23:00", 118, 46,
                "双人烤肉套餐抵扣券", 4990, 10000, 32),
        new Store(204, "江南小馆", "杭帮菜", "西湖", "南山路 128 号", "10:30–21:30", 86, 49,
                "杭帮菜午市代金券", 2990, 6800, 50),
        new Store(205, "湖畔影城", "电影", "湖滨", "延安路 52 号 5 楼", "09:30–24:00", 55, 47,
                "双人观影抵扣券", 3990, 8800, 40),
        new Store(206, "听风音乐空间", "KTV", "武林", "环城北路 75 号 3 楼", "12:00–24:00", 76, 46,
                "欢唱小包两小时券", 5900, 12800, 24)
    };

    private final JdbcTemplate db;
    private final IVoucherService vouchers;
    private final TransactionTemplate tx;
    private LocalDate prepared;

    public DemoCatalogController(JdbcTemplate db, IVoucherService vouchers, PlatformTransactionManager manager) {
        this.db = db;
        this.vouchers = vouchers;
        this.tx = new TransactionTemplate(manager);
    }

    @GetMapping("/demo/catalog")
    public Result catalog() {
        LocalDate today = LocalDate.now(ZONE);
        prepare(today);
        Map<String,Object> payload = new LinkedHashMap<>();
        List<Map<String,Object>> shops = db.queryForList(
            "SELECT id,name,type_id AS typeId,area,address,avg_price AS avgPrice," +
            "score+0 AS score,open_hours AS openHours,sold+0 AS sold,comments+0 AS comments " +
            "FROM tb_shop WHERE id BETWEEN 1 AND 14 OR id BETWEEN 201 AND 206 ORDER BY id DESC");
        for (Map<String,Object> shop : shops) {
            long id = ((Number)shop.get("id")).longValue();
            String category = id >= 201 ? STORES[(int)id-201].category : id >= 10 ? "KTV" : "餐饮";
            shop.put("category",category);
        }
        payload.put("shops", shops);
        payload.put("vouchers", db.queryForList(
            "SELECT v.id,v.shop_id AS shopId,v.title,v.sub_title AS subTitle,v.rules," +
            "v.pay_value AS payValue,v.actual_value AS actualValue,v.type+0 AS type,s.stock," +
            "s.stock+(SELECT COUNT(*) FROM tb_voucher_order o LEFT JOIN tb_order_payment p ON p.order_id=o.id " +
            "WHERE o.voucher_id=v.id AND (p.status IS NULL OR p.status NOT IN ('CANCELLED','CLOSED'))) AS initialStock," +
            "DATE_FORMAT(s.begin_time,'%Y-%m-%dT%H:%i:%s') AS beginTime," +
            "DATE_FORMAT(s.end_time,'%Y-%m-%dT%H:%i:%s') AS endTime " +
            "FROM tb_voucher v LEFT JOIN tb_seckill_voucher s ON v.id=s.voucher_id " +
            "WHERE v.status=1 AND (v.id IN (1,101) OR (v.shop_id BETWEEN 201 AND 206 " +
            "AND s.begin_time>=? AND s.begin_time<?)) ORDER BY s.begin_time DESC,v.id",
            today.minusDays(1).atStartOfDay(),today.plusDays(2).atStartOfDay()));
        payload.put("serverTime",LocalDateTime.now(ZONE).format(TIME));
        return Result.ok(payload);
    }

    // Prepare only on demand. No scheduled writes in unrelated tests or the benchmark profile.
    private synchronized void prepare(LocalDate day) {
        if (day.equals(prepared)) return;
        for (Store store : STORES) {
            try {
                db.update("INSERT INTO tb_shop(id,name,type_id,images,area,address,x,y,avg_price,sold,comments,score,open_hours)" +
                    " VALUES(?,?,?,'/store.svg',?,?,0,0,?,0,0,?,?)",
                    store.id,store.name,store.id<205 ? 1 : 2,store.area,store.address,store.price,store.score,store.hours);
            } catch (DuplicateKeyException existing) {
                // Keep existing records intact. Verify identity under the row lock below.
            }
            tx.execute(status -> {
                String name = db.queryForObject("SELECT name FROM tb_shop WHERE id=? FOR UPDATE",String.class,store.id);
                if (store.name.equals(name)) {
                    for (int offset=-1; offset<=1; offset++) {
                        ensureOffer(store,day.plusDays(offset).atStartOfDay());
                    }
                }
                return null;
            });
        }
        prepared = day;
    }

    private void ensureOffer(Store store, LocalDateTime start) {
        Integer count = db.queryForObject("SELECT COUNT(*) FROM tb_voucher v JOIN tb_seckill_voucher s " +
                "ON s.voucher_id=v.id WHERE v.shop_id=? AND s.begin_time=?",Integer.class,store.id,start);
        if (count != null && count > 0) return;
        Voucher offer = new Voucher().setShopId(store.id).setTitle(store.title)
                .setSubTitle("每人每场限领一张").setRules("仅供模拟下单，不扣款，不可核销")
                .setPayValue(store.pay).setActualValue(store.value).setStatus(1)
                .setStock(store.quantity).setBeginTime(start).setEndTime(start.plusDays(1));
        vouchers.addSeckillVoucher(offer);
    }

    private static class Store {
        final long id, pay, value;
        final String name, category, area, address, hours, title;
        final int price, score, quantity;

        Store(long id, String name, String category, String area, String address, String hours,
              int price, int score, String title, long pay, long value, int quantity) {
            this.id=id;
            this.name=name;
            this.category=category;
            this.area=area;
            this.address=address;
            this.hours=hours;
            this.price=price;
            this.score=score;
            this.title=title;
            this.pay=pay;
            this.value=value;
            this.quantity=quantity;
        }
    }
}

