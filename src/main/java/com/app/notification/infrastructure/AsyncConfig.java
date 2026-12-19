package com.app.notification.infrastructure;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/** Notification listeners run after the order's transaction has committed, on their own thread. */
@Configuration
@EnableAsync
class AsyncConfig {}
