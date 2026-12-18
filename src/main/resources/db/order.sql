-- MySQL 8，在基础表导入后执行。若已有重复订单，先核对存量数据再建唯一索引。
CREATE TABLE IF NOT EXISTS tb_order_result (
    order_id BIGINT NOT NULL PRIMARY KEY,
    user_id BIGINT UNSIGNED NOT NULL,
    voucher_id BIGINT UNSIGNED NOT NULL,
    status ENUM('PENDING','SUCCESS','FAILED') NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB;

SET @order_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'tb_voucher_order'
      AND non_unique = 0
    GROUP BY index_name
    HAVING GROUP_CONCAT(column_name ORDER BY seq_in_index) IN ('user_id,voucher_id','voucher_id,user_id')
), 'SELECT 1', 'ALTER TABLE tb_voucher_order ADD UNIQUE KEY uk_user_voucher (user_id,voucher_id)');
PREPARE order_stmt FROM @order_ddl;
EXECUTE order_stmt;
DEALLOCATE PREPARE order_stmt;
