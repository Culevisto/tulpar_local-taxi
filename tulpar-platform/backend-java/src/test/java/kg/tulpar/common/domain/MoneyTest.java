package kg.tulpar.common.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTest {

    @Test
    void computesHalfUpBasisPointsCommissionInMinorUnits() {
        Money fare = Money.kgs(27_500);
        assertThat(fare.percentageBps(300)).isEqualTo(Money.kgs(825));

        Money oddFare = Money.kgs(21_550); // 21550 * 300 / 10000 = 646.5 -> 647 HALF_UP
        assertThat(oddFare.percentageBps(300)).isEqualTo(Money.kgs(647));
    }

    @Test
    void supportsExactAdditionSubtractionAndNegation() {
        Money net = Money.kgs(27_500).subtract(Money.kgs(825));
        assertThat(net.minorUnits()).isEqualTo(26_675);
        assertThat(Money.kgs(825).negate().minorUnits()).isEqualTo(-825);
        assertThat(net.add(Money.kgs(825))).isEqualTo(Money.kgs(27_500));
    }

    @Test
    void rejectsNonKgsCurrency() {
        assertThatThrownBy(() -> new Money(100, "USD"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
