package edu.szu.moments.appointments;

import java.util.ArrayList;
import java.util.List;
import edu.szu.moments.appointments.AppointmentModels.Conditions;

final class AppointmentConditionsCodec {
    private AppointmentConditionsCodec() {}

    static String encodeAccounts(List<String> accounts) {
        return accounts == null ? "" : String.join("\n", accounts);
    }

    static String encodeUserIds(List<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) return "";
        return userIds.stream().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse("");
    }

    static List<String> decodeAccounts(String value) {
        if (value == null || value.isBlank()) return List.of();
        List<String> result = new ArrayList<>();
        for (String item : value.split("\\n")) if (!item.isBlank()) result.add(item);
        return result;
    }

    static List<Long> decodeUserIds(String value) {
        if (value == null || value.isBlank()) return List.of();
        List<Long> result = new ArrayList<>();
        for (String item : value.split(",")) if (!item.isBlank()) result.add(Long.parseLong(item.trim()));
        return result;
    }

    static Conditions decode(String accounts, String userIds, String note) {
        return new Conditions(decodeAccounts(accounts), decodeUserIds(userIds), note);
    }
}
