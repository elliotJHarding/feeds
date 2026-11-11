package com.harding.feeds.baby;

import com.harding.feeds.dto.BabyDto;
import com.harding.feeds.entity.AppUser;
import com.harding.feeds.entity.Baby;
import com.harding.feeds.entity.FamilyGroup;
import com.harding.feeds.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The night window is family data: one parent sets bedtime and wake time, and the other parent
 * reads the same values. It is stored as minutes after local midnight.
 */
class BabyNightWindowTest extends IntegrationTest {

    private static final int SEVEN_PM = 19 * 60;
    private static final int SEVEN_AM = 7 * 60;

    private AppUser parent;
    private AppUser partner;
    private Baby baby;

    @BeforeEach
    void setUp() {
        FamilyGroup family = group();
        parent = userIn(family, "parent@family.com");
        partner = userIn(family, "partner@family.com");
        baby = babyIn(family);
    }

    @Test
    void newBaby_hasNoNightWindow() throws Exception {
        getAs(parent, "/babies")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bedtimeMinute").doesNotExist())
                .andExpect(jsonPath("$[0].wakeMinute").doesNotExist());
    }

    @Test
    void nightWindowSetByOneParent_isReadByTheOther() throws Exception {
        putAs(parent, "/babies/" + baby.getId(), babyWithNight(SEVEN_PM, SEVEN_AM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bedtimeMinute").value(SEVEN_PM))
                .andExpect(jsonPath("$.wakeMinute").value(SEVEN_AM));

        getAs(partner, "/babies")
                .andExpect(jsonPath("$[0].bedtimeMinute").value(SEVEN_PM))
                .andExpect(jsonPath("$[0].wakeMinute").value(SEVEN_AM));
    }

    @Test
    void minuteOutsideTheDay_isRejected() throws Exception {
        putAs(parent, "/babies/" + baby.getId(), babyWithNight(24 * 60, SEVEN_AM))
                .andExpect(status().isBadRequest());
    }

    private BabyDto babyWithNight(int bedtimeMinute, int wakeMinute) {
        return new BabyDto()
                .name(baby.getName())
                .dateOfBirth(baby.getDateOfBirth())
                .bedtimeMinute(bedtimeMinute)
                .wakeMinute(wakeMinute);
    }
}
