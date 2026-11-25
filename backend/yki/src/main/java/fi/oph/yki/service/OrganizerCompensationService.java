package fi.oph.yki.service;

import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.PartialExamType;
import java.math.BigDecimal;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * The amount an organizer has the right to invoice for one registration, from configuration.
 * Built like {@link ExamFeeService}: a full exam is compensated by its level and a partial exam
 * by its subtests.
 */
@Service
public class OrganizerCompensationService {

  private final BigDecimal perus;
  private final BigDecimal keski;
  private final BigDecimal ylin;
  private final BigDecimal read;
  private final BigDecimal listen;
  private final BigDecimal write;
  private final BigDecimal speak;

  // Required rather than defaulted: a missing compensation should stop the application from
  // starting, not put a made-up amount on a report that organizers are invoiced by.
  public OrganizerCompensationService(final Environment environment) {
    perus = environment.getRequiredProperty("app.organizer-compensation.perus", BigDecimal.class);
    keski = environment.getRequiredProperty("app.organizer-compensation.keski", BigDecimal.class);
    ylin = environment.getRequiredProperty("app.organizer-compensation.ylin", BigDecimal.class);
    read = environment.getRequiredProperty("app.organizer-compensation.read", BigDecimal.class);
    listen = environment.getRequiredProperty("app.organizer-compensation.listen", BigDecimal.class);
    write = environment.getRequiredProperty("app.organizer-compensation.write", BigDecimal.class);
    speak = environment.getRequiredProperty("app.organizer-compensation.speak", BigDecimal.class);
  }

  /**
   * A subtest is compensated the same whatever the session's level. A subtest outside the session
   * type's pool has no compensation.
   */
  public BigDecimal organizerCompensation(
    final ExamSessionType examSessionType,
    final String levelCode,
    final PartialExamType partialExamType
  ) {
    return switch (examSessionType) {
      case FULL -> fullExamCompensation(levelCode);
      case READ_SPEAK -> switch (partialExamType) {
        case ALL_PARTS -> read.add(speak);
        case READ -> read;
        case SPEAK -> speak;
        default -> throw uncompensated(examSessionType, partialExamType);
      };
      case LISTEN_WRITE -> switch (partialExamType) {
        case ALL_PARTS -> listen.add(write);
        case LISTEN -> listen;
        case WRITE -> write;
        default -> throw uncompensated(examSessionType, partialExamType);
      };
    };
  }

  private BigDecimal fullExamCompensation(final String levelCode) {
    return switch (levelCode) {
      case "PERUS" -> perus;
      case "KESKI" -> keski;
      case "YLIN" -> ylin;
      default -> throw new IllegalArgumentException("Unknown level code: " + levelCode);
    };
  }

  private static IllegalArgumentException uncompensated(
    final ExamSessionType examSessionType,
    final PartialExamType partialExamType
  ) {
    return new IllegalArgumentException(
      "No organizer compensation for partial exam type " + partialExamType + " in a " + examSessionType + " session"
    );
  }
}
