package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.PartialExamType;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.env.MockEnvironment;

class OrganizerCompensationServiceTest {

  private OrganizerCompensationService organizerCompensationService;

  @BeforeEach
  void setup() {
    organizerCompensationService = new OrganizerCompensationService(compensations());
  }

  private static MockEnvironment compensations() {
    return new MockEnvironment()
      .withProperty("app.organizer-compensation.perus", "100")
      .withProperty("app.organizer-compensation.keski", "110")
      .withProperty("app.organizer-compensation.ylin", "120")
      .withProperty("app.organizer-compensation.read", "25")
      .withProperty("app.organizer-compensation.listen", "26.50")
      .withProperty("app.organizer-compensation.write", "40")
      .withProperty("app.organizer-compensation.speak", "50");
  }

  @ParameterizedTest
  @CsvSource(
    {
      "FULL, PERUS, ALL_PARTS, 100",
      "FULL, KESKI, ALL_PARTS, 110",
      "FULL, YLIN, ALL_PARTS, 120",
      "READ_SPEAK, KESKI, ALL_PARTS, 75",
      "READ_SPEAK, KESKI, READ, 25",
      "READ_SPEAK, KESKI, SPEAK, 50",
      "LISTEN_WRITE, KESKI, ALL_PARTS, 66.50",
      "LISTEN_WRITE, KESKI, LISTEN, 26.50",
      "LISTEN_WRITE, KESKI, WRITE, 40",
      // A subtest is compensated the same whatever the level.
      "READ_SPEAK, PERUS, READ, 25",
      "LISTEN_WRITE, YLIN, WRITE, 40",
    }
  )
  void testOrganizerCompensation(
    final ExamSessionType examSessionType,
    final String levelCode,
    final PartialExamType partialExamType,
    final BigDecimal expected
  ) {
    assertEquals(
      0,
      expected.compareTo(
        organizerCompensationService.organizerCompensation(examSessionType, levelCode, partialExamType)
      )
    );
  }

  @ParameterizedTest
  @CsvSource({ "READ_SPEAK, LISTEN", "READ_SPEAK, WRITE", "LISTEN_WRITE, READ", "LISTEN_WRITE, SPEAK" })
  void testSubtestOutsideTheSessionsPoolHasNoCompensation(
    final ExamSessionType examSessionType,
    final PartialExamType partialExamType
  ) {
    assertThrows(
      IllegalArgumentException.class,
      () -> organizerCompensationService.organizerCompensation(examSessionType, "KESKI", partialExamType)
    );
  }

  @Test
  void testMissingCompensationStopsStartup() {
    final MockEnvironment onlyOneCompensation = new MockEnvironment()
      .withProperty("app.organizer-compensation.perus", "100");

    assertThrows(IllegalStateException.class, () -> new OrganizerCompensationService(onlyOneCompensation));
  }
}
