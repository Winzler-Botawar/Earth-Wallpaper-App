# Surface imagery and elevation

The bundled global base map uses the NASA GIBS Blue Marble Next Generation layer from MODIS. Its 800 local tiles are 2048 × 2048 pixels each and cover both poles. Their combined grid is 81,920 × 40,960, approximately 489 metres per map sample at the equator. The 8192 × 4096 overview uses the same imagery. The original bathymetry shading is not part of this GIBS layer.

- [NASA GIBS](https://www.earthdata.nasa.gov/data/tools/gibs)
- [GIBS WMTS service metadata](https://gibs.earthdata.nasa.gov/wmts/epsg4326/best/wmts.cgi?SERVICE=WMTS&REQUEST=GetCapabilities)

The sky uses the four NASA star-map quadrants bundled in the original Earth application. This Android port preserves 16,384 × 8,192 samples using ETC textures. NASA's 2016 Black Marble supplies the city emission layer.

- [NASA Scientific Visualization Studio star maps](https://svs.gsfc.nasa.gov/4851/)
- [NASA Earth at Night](https://science.nasa.gov/earth/earth-observatory/earth-at-night/)

## Satellite imagery

The detail imagery uses EOX's 2023 Sentinel-2 cloudless WMTS layer. The image data contains modified Copernicus Sentinel data from 2023 and is released under the Creative Commons Attribution-NonCommercial-ShareAlike 4.0 International license. Attribute EOX and the Sentinel-2 Copernicus data. Commercial redistribution requires a separate license from EOX.

- Layer information: https://tiles.maps.eox.at/wmts/1.0.0/WMTSCapabilities.xml
- EOX cloudless imagery: https://cloudless.eox.at/
- License: https://creativecommons.org/licenses/by-nc-sa/4.0/

The orbital Sentinel-2 imagery uses the public-domain [Natural Earth 1:10m land polygons](https://www.naturalearthdata.com/downloads/10m-physical-vectors/10m-land/) to retain the Blue Marble ocean. The coastline mask has 131,072 samples around the equator.

The global lights overview stores city intensity in red and antialiased Natural Earth ocean coverage in green. Low-altitude coastal tiles derive their water coverage from the higher-resolution scan lines of the same land polygons.

## Elevation

Shallow-water rendering uses depths from NOAA's ETOPO1 global relief model (Amante and Eakins, 2009). The bundled 4096 × 2048 map resamples the 5-arc-minute subset of the grid. Its texels approximate the local depth. Seabed colour and moving caustics are procedural.

- [ETOPO1 data and citation](https://doi.org/10.7289/V5C8276M)
- [NOAA CoastWatch ETOPO1 dataset](https://coastwatch.pfeg.noaa.gov/erddap/griddap/etopo180.html)

The Filament material reads the global SRTM15+ height field from the original project's Geography atlas, supplemented by Terrarium tiles over land.

- [GMT elevation catalog](https://www.generic-mapping-tools.org/remote-datasets/earth-relief.html)
- [Global relief tiles](https://oceania.generic-mapping-tools.org/server/earth/earth_relief/earth_relief_03m_p/)

Terrain height comes from AWS Terrain Tiles in Terrarium PNG format, published by Tilezen. Terrarium encodes elevation in metres across the RGB channels. Its elevation data is assembled from public datasets including SRTM and is intended to be attributed to the listed source organizations.

- Tile format and source documentation: https://github.com/tilezen/joerd/blob/master/docs/formats.md
- Attribution guidance: https://github.com/tilezen/joerd/blob/master/docs/attribution.md
- Tile endpoint: https://elevation-tiles-prod.s3.amazonaws.com/terrarium/

The app bundles a limited set of Sentinel-2 and Terrarium tiles. Other regions stream on demand. A compact land-coverage index derived from Natural Earth identifies ocean tiles.

## Live clouds

NASA GIBS supplies GOES-East, GOES-West and Himawari infrared imagery. EUMETSAT supplies two regional infrared images, fetched at 4096 × 4096 and retained at native regional resolution alongside the 4096 × 2048 global composite. The FCI 10.5 µm sector over Europe, Africa and the eastern Atlantic has a 10-minute observation interval. The SEVIRI 10.8 µm Indian Ocean sector has a 15-minute interval. The running app checks hourly, blends overlapping observations by viewing angle and edge distance, and retains each successful frame locally. The UW-SSEC composite supplies the background outside coverage when available.

- [NASA GIBS catalog](https://gibs.earthdata.nasa.gov/wms/epsg4326/best/wms.cgi?SERVICE=WMS&REQUEST=GetCapabilities)
- [EUMETSAT catalog](https://view.eumetsat.int/geoserver/ows?service=WMS&version=1.3.0&request=GetCapabilities)

月面颜色贴图来自 NASA Scientific Visualization Studio 的 CGI Moon Kit，基于 LRO / LROC WAC 观测，鸣谢 NASA、GSFC 和 Arizona State University。https://svs.gsfc.nasa.gov/4720/

## Weather

Current temperature and weather conditions are provided by WeatherAPI.com. Values are rounded for display and condition codes are mapped to the app's icons.

- Source: https://www.weatherapi.com/
- Terms: https://www.weatherapi.com/terms.aspx

Weather fallback uses MET Norway Locationforecast model forecasts, rounded coordinates only when weather is enabled. Attribution: MET Norway, https://www.met.no/ , CC BY 4.0 https://creativecommons.org/licenses/by/4.0/ . https://api.met.no/doc/TermsOfService
