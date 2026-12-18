package com.nearperks.order;

import lombok.Value;

@Value
public class Reservation {
    long orderId;
    long userId;
    long voucherId;
    String status;
}
