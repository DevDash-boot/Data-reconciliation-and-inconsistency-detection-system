package com.example.recon.matching;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 순액(원 금액 - 취소·환불액)과 상태를 비교한다. (#78) 순액이 다르면 원 금액과 취소액도 함께 남긴다. */
public final class NetAmountStrategy implements MatchingStrategy {

    public static final String NAME = "NET";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<FieldDiff> compare(Row a, Row b) {
        List<FieldDiff> diffs = new ArrayList<>(4);
        if (a.netAmount() != b.netAmount()) {
            diffs.add(diff("netAmount", a.netAmount(), b.netAmount()));
            diffs.add(diff("gross", a.amount(), b.amount()));
            diffs.add(diff("cancel", a.cancelAmount(), b.cancelAmount()));
        }
        if (!Objects.equals(a.status(), b.status())) {
            diffs.add(new FieldDiff("status", a.status(), b.status()));
        }
        return diffs;
    }

    private static FieldDiff diff(String field, long a, long b) {
        return new FieldDiff(field, String.valueOf(a), String.valueOf(b));
    }
}
