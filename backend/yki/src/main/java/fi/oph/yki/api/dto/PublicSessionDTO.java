package fi.oph.yki.api.dto;

import lombok.Builder;

/**
 * `user` is null when nobody is logged in.
 */
@Builder
public record PublicSessionDTO(PublicSessionUserDTO user) {}
