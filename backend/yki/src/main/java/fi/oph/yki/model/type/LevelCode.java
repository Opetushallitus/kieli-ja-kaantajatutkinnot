package fi.oph.yki.model.type;

public enum LevelCode {
  PERUS,
  KESKI,
  YLIN;

  /** Level codes kitu (kielitutkintorekisteri) uses for YKI results. */
  public static LevelCode fromKituLevel(final String kituLevel) {
    return switch (kituLevel) {
      case "PT" -> PERUS;
      case "KT" -> KESKI;
      case "YT" -> YLIN;
      default -> throw new IllegalArgumentException("Unknown exam level: " + kituLevel);
    };
  }
}
