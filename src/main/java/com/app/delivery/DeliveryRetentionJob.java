package com.app.delivery;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class DeliveryRetentionJob {
    private final JdbcTemplate db;
    DeliveryRetentionJob(JdbcTemplate db){this.db=db;}
    @Scheduled(cron="0 40 3 * * *")
    void purgeOldLocationHistory(){
        db.update("delete from delivery_location_history where recorded_at<now()-interval '30 days'");
    }
}
