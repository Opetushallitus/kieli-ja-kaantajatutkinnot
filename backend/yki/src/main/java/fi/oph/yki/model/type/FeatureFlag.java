package fi.oph.yki.model.type;

public enum FeatureFlag {
  V2("v2");

  private final String propertyKey;

  FeatureFlag(final String propertyKey) {
    this.propertyKey = propertyKey;
  }

  public String getPropertyKey() {
    return this.propertyKey;
  }
}
