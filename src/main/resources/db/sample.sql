SET NAMES utf8mb4;
INSERT INTO tb_voucher (id,shop_id,title,sub_title,rules,pay_value,actual_value,type,status)
VALUES (101,1,'午市双人餐抵扣券','每人限领一张','仅供本地体验，无实际支付',1990,5000,1,1);
INSERT INTO tb_seckill_voucher(voucher_id,stock,begin_time,end_time)
VALUES (101,100,NOW()-INTERVAL 1 DAY,NOW()+INTERVAL 30 DAY);
