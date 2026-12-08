package fi.oph.yki.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import fi.oph.yki.PostgresTestcontainerConfig;
import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import javax.sql.DataSource;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.changelog.ChangeLogParameters;
import liquibase.database.core.PostgresDatabase;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.parser.ChangeLogParserFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
class OrganizerCompensationMigrationTest {

  @Resource
  private DataSource dataSource;

  @Resource
  private OrganizerCompensationScheduleRepository scheduleRepository;

  @ParameterizedTest
  @CsvSource(
    {
      "PERUS, 91.00, 16.00, 16.00, 26.00, 32.00",
      "KESKI, 80.00, 14.00, 14.00, 23.00, 28.00",
      "YLIN, 121.00, 22.00, 22.00, 35.00, 42.00",
    }
  )
  void testInitialMigrationInstallsConfirmedRates(
    final String level,
    final BigDecimal fullExam,
    final BigDecimal read,
    final BigDecimal listen,
    final BigDecimal write,
    final BigDecimal speak
  ) {
    final var schedules = scheduleRepository.findAllByOrderByEffectiveFromAsc();
    assertEquals(1, schedules.size());
    final var schedule = schedules.get(0);
    assertEquals(LocalDate.of(2026, 12, 8), schedule.getEffectiveFrom());
    assertEquals(3, schedule.getRates().size());
    final var rate = schedule
      .getRates()
      .stream()
      .filter(candidate -> candidate.getLevelCode().equals(level))
      .findFirst()
      .orElseThrow();
    assertEquals(
      List.of(fullExam, read, listen, write, speak),
      List.of(rate.getFullExam(), rate.getRead(), rate.getListen(), rate.getWrite(), rate.getSpeak())
    );
  }

  @ParameterizedTest
  @ValueSource(booleans = { false, true })
  void testExistingRatesArePreservedOrConflictingAmountsAreRejected(final boolean conflicting) throws Exception {
    // Exercise the real changeSets in an isolated schema, including the old column removed from the entity.
    try (final var connection = dataSource.getConnection(); final var resources = new ClassLoaderResourceAccessor()) {
      connection.setAutoCommit(true);
      final var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      jdbc.execute("CREATE SCHEMA compensation_migration_test");
      try {
        connection.setSchema("compensation_migration_test");
        final var database = new PostgresDatabase();
        database.setConnection(new JdbcConnection(connection));
        database.setDefaultSchemaName("compensation_migration_test");
        database.setLiquibaseSchemaName("compensation_migration_test");
        final String path = "db/changelog/db.changelog-1.0.xml";
        final var changelog = ChangeLogParserFactory
          .getInstance()
          .getParser(path, resources)
          .parse(path, new ChangeLogParameters(database), resources);
        changelog
          .getChangeSets()
          .removeIf(changeSet ->
            !List
              .of("2026-12-04-add-organizer-compensation-schedule", "2026-12-08-organizer-compensation-by-level")
              .contains(changeSet.getId())
          );
        final var liquibase = new Liquibase(changelog, resources, database);
        liquibase.update(1, new Contexts(), new LabelExpression());

        jdbc.execute(
          "INSERT INTO organizer_compensation_schedule (id, effective_from) VALUES (1, '2026-01-01'), (2, '2026-07-01')"
        );
        jdbc.execute(
          """
          INSERT INTO organizer_compensation_rate
            (schedule_id, language_code, level_code, full_exam, read, listen, write, speak)
          VALUES
            (1, 'fin', 'KESKI', 110, 25, 26.50, 40, 50),
            (1, 'swe', 'KESKI', 110, 25, 26.50, 40, 50),
            (1, 'fin', 'PERUS', 100, 25, 26.50, 40, 50),
            (2, 'fin', 'KESKI', 125.75, 25, 26.50, 40, 50)
          """
        );

        if (conflicting) {
          jdbc.execute("UPDATE organizer_compensation_rate SET speak = 60 WHERE language_code = 'swe'");
          assertThrows(LiquibaseException.class, () -> liquibase.update(new Contexts(), new LabelExpression()));
          assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM organizer_compensation_rate", Integer.class));
          assertEquals(
            60,
            jdbc.queryForObject(
              "SELECT speak FROM organizer_compensation_rate WHERE language_code = 'swe'",
              Integer.class
            )
          );
        } else {
          liquibase.update(new Contexts(), new LabelExpression());
          assertEquals(
            List.of(
              "1:KESKI:110.00:25.00:26.50:40.00:50.00",
              "1:PERUS:100.00:25.00:26.50:40.00:50.00",
              "2:KESKI:125.75:25.00:26.50:40.00:50.00"
            ),
            jdbc.queryForList(
              "SELECT concat_ws(':', schedule_id, level_code, full_exam, read, listen, write, speak) FROM organizer_compensation_rate ORDER BY schedule_id, level_code",
              String.class
            )
          );
          assertEquals(
            0,
            jdbc.queryForObject(
              "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'compensation_migration_test' AND table_name = 'organizer_compensation_rate' AND column_name = 'language_code'",
              Integer.class
            )
          );
          assertThrows(
            DataIntegrityViolationException.class,
            () ->
              jdbc.execute(
                """
            INSERT INTO organizer_compensation_rate (schedule_id, level_code, full_exam, read, listen, write, speak)
            VALUES (1, 'KESKI', 110, 25, 26.50, 40, 50)
            """
              )
          );
        }
      } finally {
        connection.setAutoCommit(true);
        connection.setSchema("public");
        jdbc.execute("DROP SCHEMA compensation_migration_test CASCADE");
      }
    }
  }
}
