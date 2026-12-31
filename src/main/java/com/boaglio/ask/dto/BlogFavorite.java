package com.boaglio.ask.dto;

/**
 * One favorite tech series or movie, as in /favorites.json of the blog.
 *
 * @param type series or movie
 * @param year the first one
 */
public record BlogFavorite(String type, int year, String years, String namePt, String nameEn, String descriptionPt,
                           String descriptionEn) {}
