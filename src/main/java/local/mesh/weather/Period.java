package local.mesh.weather;

/**
 * One forecast period from the NWS API (an hour, or a day/night half).
 *
 * @param precipChance probability of precipitation in percent, or null when NWS gives none
 */
public record Period(String name, boolean daytime, int temperature, String temperatureUnit,
                     String shortForecast, String windSpeed, String windDirection, Integer precipChance) {
}
