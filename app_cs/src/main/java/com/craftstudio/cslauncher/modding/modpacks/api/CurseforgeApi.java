package com.craftstudio.cslauncher.modding.modpacks.api;

import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.kdt.mcgui.ProgressLayout;
import com.craftstudio.cslauncher.R;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;
import com.craftstudio.cslauncher.Tools;
import com.craftstudio.cslauncher.downloader.AcquireableTaskMetadata;
import com.craftstudio.cslauncher.downloader.Downloader;
import com.craftstudio.cslauncher.tasks.mojson.mirrors.DownloadMirror;
import com.craftstudio.cslauncher.modding.fabric.FabriclikeUtils;
import com.craftstudio.cslauncher.modding.forge.ForgelikeUtils;
import com.craftstudio.cslauncher.modding.modpacks.api.modloader.FabriclikeLoaderInstaller;
import com.craftstudio.cslauncher.modding.modpacks.api.modloader.ForgelikeLoaderInstaller;
import com.craftstudio.cslauncher.modding.modpacks.api.modloader.LoaderInstaller;
import com.craftstudio.cslauncher.modding.modpacks.models.Constants;
import com.craftstudio.cslauncher.modding.modpacks.models.CurseManifest;
import com.craftstudio.cslauncher.modding.modpacks.models.ModDetail;
import com.craftstudio.cslauncher.modding.modpacks.models.ModItem;
import com.craftstudio.cslauncher.modding.modpacks.models.SearchFilters;
import com.craftstudio.cslauncher.modding.modpacks.models.SearchResult;
import com.craftstudio.cslauncher.progresskeeper.ProgressKeeper;
import com.craftstudio.cslauncher.utils.FileUtils;
import com.craftstudio.cslauncher.utils.GsonJsonUtils;
import com.craftstudio.cslauncher.utils.ZipUtils;

public class CurseforgeApi implements ModpackApi{
    private static final Pattern sMcVersionPattern = Pattern.compile("([0-9]+)\\.([0-9]+)\\.?([0-9]+)?");
    private static final int ALGO_SHA_1 = 1;
    // Stolen from
    // https://github.com/AnzhiZhang/CurseForgeModpackDownloader/blob/6cb3f428459f0cc8f444d16e54aea4cd1186fd7b/utils/requester.py#L93
    private static final int CURSEFORGE_MINECRAFT_GAME_ID = 432;
    private static final int CURSEFORGE_MODPACK_CLASS_ID = 4471;
    // https://api.curseforge.com/v1/categories?gameId=432 and search for "Mods" (case-sensitive)
    private static final int CURSEFORGE_MOD_CLASS_ID = 6;
    private static final int CURSEFORGE_SORT_RELEVANCY = 1;
    private static final int CURSEFORGE_PAGINATION_SIZE = 50;
    private static final int CURSEFORGE_PAGINATION_END_REACHED = -1;
    private static final int CURSEFORGE_PAGINATION_ERROR = -2;

    private final ApiHandler mApiHandler;
    public CurseforgeApi(String apiKey) {
        mApiHandler = new ApiHandler(com.craftstudio.cslauncher.net.CsBackend.curseforgeBase(apiKey), apiKey);
    }

    @Override
    public SearchResult searchMod(SearchFilters searchFilters, SearchResult previousPageResult) {
        CurseforgeSearchResult curseforgeSearchResult = (CurseforgeSearchResult) previousPageResult;

        HashMap<String, Object> params = new HashMap<>();
        params.put("gameId", CURSEFORGE_MINECRAFT_GAME_ID);
        params.put("classId", searchFilters.isModpack
                ? CURSEFORGE_MODPACK_CLASS_ID : searchFilters.contentType.curseforgeClassId);
        params.put("searchFilter", searchFilters.name);
        params.put("sortField", sortFieldFor(searchFilters.sort));
        params.put("sortOrder", "desc");
        if(!searchFilters.isModpack && searchFilters.category != null && !searchFilters.category.isEmpty()) {
            int categoryId = categoryIdFor(searchFilters.contentType, searchFilters.category);
            if(categoryId == 0) {
                // No matching CurseForge category, an unfiltered list would mix unrelated results in
                CurseforgeSearchResult emptyResult = curseforgeSearchResult != null
                        ? curseforgeSearchResult : new CurseforgeSearchResult();
                emptyResult.results = new ModItem[0];
                return emptyResult;
            }
            params.put("categoryId", categoryId);
        }
        if(searchFilters.mcVersion != null && !searchFilters.mcVersion.isEmpty())
            params.put("gameVersion", searchFilters.mcVersion);
        if(searchFilters.modLoader != null && !searchFilters.modLoader.isEmpty()) {
            // CF modLoaderType: 1=Forge, 4=Fabric, 5=Quilt, 6=NeoForge
            int modLoaderType = 0;
            switch(searchFilters.modLoader.toLowerCase()) {
                case "forge":    modLoaderType = 1; break;
                case "fabric":   modLoaderType = 4; break;
                case "quilt":    modLoaderType = 5; break;
                case "neoforge": modLoaderType = 6; break;
            }
            if(modLoaderType != 0) params.put("modLoaderType", modLoaderType);
        }
        if(previousPageResult != null)
            params.put("index", curseforgeSearchResult.previousOffset);

        JsonObject response = mApiHandler.get("mods/search", params, JsonObject.class);
        if(response == null) return null;
        JsonArray dataArray = response.getAsJsonArray("data");
        if(dataArray == null) return null;
        JsonObject paginationInfo = response.getAsJsonObject("pagination");
        ArrayList<ModItem> modItemList = new ArrayList<>(dataArray.size());
        for(int i = 0; i < dataArray.size(); i++) {
            JsonObject dataElement = dataArray.get(i).getAsJsonObject();
            JsonElement allowModDistribution = dataElement.get("allowModDistribution");
            // Gson automatically casts null to false, which leans to issues
            // So, only check the distribution flag if it is non-null
            boolean restricted = !allowModDistribution.isJsonNull() && !allowModDistribution.getAsBoolean();
            // For modpacks, skip restricted entries entirely (same as before)
            // For individual mods, keep them so we can show the CF website dialog
            if (restricted && searchFilters.isModpack) {
                Log.i("CurseforgeApi", "Skipping modpack "+dataElement.get("name").getAsString() + " because curseforge sucks");
                continue;
            }
            JsonObject logo = dataElement.getAsJsonObject("logo");
            String thumbnailUrl = (logo != null && logo.has("thumbnailUrl") && !logo.get("thumbnailUrl").isJsonNull())
                    ? logo.get("thumbnailUrl").getAsString() : "";
            ModItem modItem = new ModItem(Constants.SOURCE_CURSEFORGE,
                    searchFilters.isModpack,
                    dataElement.get("id").getAsString(),
                    dataElement.get("name").getAsString(),
                    dataElement.get("summary").getAsString(),
                    thumbnailUrl);
            modItem.isRestricted = restricted;
            // Capture the mod page URL from CF API for use in restriction dialog
            JsonObject links = dataElement.getAsJsonObject("links");
            if (links != null && links.has("websiteUrl") && !links.get("websiteUrl").isJsonNull()) {
                modItem.websiteUrl = links.get("websiteUrl").getAsString();
            } else {
                // Fallback using slug if available, otherwise numeric id
                String slug = dataElement.has("slug") && !dataElement.get("slug").isJsonNull()
                        ? dataElement.get("slug").getAsString() : modItem.id;
                modItem.websiteUrl = "https://www.curseforge.com/minecraft/mc-mods/" + slug;
            }
            fillSearchMeta(modItem, dataElement);
            modItemList.add(modItem);
        }
        if(curseforgeSearchResult == null) curseforgeSearchResult = new CurseforgeSearchResult();
        curseforgeSearchResult.results = modItemList.toArray(new ModItem[0]);
        curseforgeSearchResult.totalResultCount = paginationInfo.get("totalCount").getAsInt();
        curseforgeSearchResult.previousOffset += dataArray.size();
        return curseforgeSearchResult;

    }

    /**
     * Fetches one project by its numeric id with the same metadata a search hit carries
     * (slug, author, downloads, loaders, versions, latest file indexes). Null when the API
     * fails or the project does not exist.
     */
    @Nullable
    public ModItem getMod(@NonNull String modId) {
        JsonObject response = mApiHandler.get(String.format("mods/%s", modId), JsonObject.class);
        JsonObject data = GsonJsonUtils.getJsonObjectSafe(response, "data");
        if (data == null || !data.has("id")) return null;
        JsonElement allowModDistribution = data.get("allowModDistribution");
        boolean restricted = allowModDistribution != null && !allowModDistribution.isJsonNull() && !allowModDistribution.getAsBoolean();
        JsonObject logo = GsonJsonUtils.getJsonObjectSafe(data, "logo");
        String thumbnailUrl = logo != null ? GsonJsonUtils.getStringSafe(logo, "thumbnailUrl") : null;
        if (thumbnailUrl == null && logo != null) thumbnailUrl = GsonJsonUtils.getStringSafe(logo, "url");
        String name = GsonJsonUtils.getStringSafe(data, "name");
        String summary = GsonJsonUtils.getStringSafe(data, "summary");
        ModItem item = new ModItem(Constants.SOURCE_CURSEFORGE, false, data.get("id").getAsString(),
                name == null ? "" : name, summary == null ? "" : summary, thumbnailUrl == null ? "" : thumbnailUrl);
        item.isRestricted = restricted;
        JsonObject links = GsonJsonUtils.getJsonObjectSafe(data, "links");
        String website = links != null ? GsonJsonUtils.getStringSafe(links, "websiteUrl") : null;
        if (website == null) {
            String slug = GsonJsonUtils.getStringSafe(data, "slug");
            website = "https://www.curseforge.com/minecraft/mc-mods/" + (slug != null ? slug : item.id);
        }
        item.websiteUrl = website;
        fillSearchMeta(item, data);
        return item;
    }

    /** Maps the shared sort constants to CurseForge's ModsSearchSortField values */
    private static int sortFieldFor(String sort) {
        if(sort == null) return CURSEFORGE_SORT_RELEVANCY;
        switch (sort) {
            case SearchFilters.SORT_DOWNLOADS: return 6;
            case SearchFilters.SORT_FOLLOWS:   return 2;
            case SearchFilters.SORT_NEWEST:    return 11;
            case SearchFilters.SORT_UPDATED:   return 3;
            default:                           return CURSEFORGE_SORT_RELEVANCY;
        }
    }

    private static final String[] CATEGORY_SLUGS = {
            "optimization", "utility", "library", "adventure", "technology", "magic", "worldgen",
            "storage", "decoration", "equipment", "food", "mobs"};
    private static final int[] CATEGORY_IDS = {
            6814, 5191, 421, 422, 412, 419, 406,
            420, 424, 434, 436, 411};
    private static final String[] WORLD_CATEGORY_SLUGS = {"adventure", "survival", "creation", "game-map", "parkour", "puzzle", "modded-world"};
    private static final int[] WORLD_CATEGORY_IDS = {248, 253, 249, 250, 251, 252, 4464};
    private static final String[] PACK_CATEGORY_SLUGS = {"realistic", "16x", "32x", "64x", "128x"};
    private static final int[] PACK_CATEGORY_IDS = {400, 393, 394, 395, 396};

    /** @return the CurseForge category id matching a Modrinth category slug, or 0 if there is none */
    static int categoryIdFor(com.craftstudio.cslauncher.modding.modpacks.models.ContentType type, String slug) {
        String[] slugs;
        int[] ids;
        switch (type) {
            case MOD: slugs = CATEGORY_SLUGS; ids = CATEGORY_IDS; break;
            case RESOURCE_PACK: slugs = PACK_CATEGORY_SLUGS; ids = PACK_CATEGORY_IDS; break;
            case WORLD: slugs = WORLD_CATEGORY_SLUGS; ids = WORLD_CATEGORY_IDS; break;
            default: return 0;
        }
        for(int i = 0; i < slugs.length; i++) {
            if(slugs[i].equals(slug)) return ids[i];
        }
        return 0;
    }

    private static String slugForCategoryId(int id) {
        for(int i = 0; i < CATEGORY_IDS.length; i++) if(CATEGORY_IDS[i] == id) return CATEGORY_SLUGS[i];
        for(int i = 0; i < PACK_CATEGORY_IDS.length; i++) if(PACK_CATEGORY_IDS[i] == id) return PACK_CATEGORY_SLUGS[i];
        for(int i = 0; i < WORLD_CATEGORY_IDS.length; i++) if(WORLD_CATEGORY_IDS[i] == id) return WORLD_CATEGORY_SLUGS[i];
        return null;
    }

    static String loaderNameFor(int modLoaderType) {
        switch (modLoaderType) {
            case 1: return "forge";
            case 4: return "fabric";
            case 5: return "quilt";
            case 6: return "neoforge";
            default: return null;
        }
    }

    /** Reads the extra fields the library cards need out of a search result entry */
    private static void fillSearchMeta(ModItem item, JsonObject data) {
        try {
            item.slug = GsonJsonUtils.getStringSafe(data, "slug");
            item.dateModified = GsonJsonUtils.getStringSafe(data, "dateModified");
            JsonElement downloads = data.get("downloadCount");
            if(downloads != null && !downloads.isJsonNull()) item.downloads = (long) downloads.getAsDouble();
            JsonElement thumbsUp = data.get("thumbsUpCount");
            if(thumbsUp != null && !thumbsUp.isJsonNull()) item.follows = thumbsUp.getAsLong();

            JsonArray authors = GsonJsonUtils.getJsonArraySafe(data, "authors");
            if(authors != null && authors.size() > 0 && authors.get(0).isJsonObject()) {
                item.author = GsonJsonUtils.getStringSafe(authors.get(0).getAsJsonObject(), "name");
            }

            ArrayList<String> categories = new ArrayList<>();
            JsonArray categoryArray = GsonJsonUtils.getJsonArraySafe(data, "categories");
            if(categoryArray != null) {
                for(JsonElement element : categoryArray) {
                    if(!element.isJsonObject()) continue;
                    JsonObject category = element.getAsJsonObject();
                    String slug = slugForCategoryId(GsonJsonUtils.getIntSafe(category, "id", 0));
                    if(slug == null) slug = GsonJsonUtils.getStringSafe(category, "name");
                    if(slug != null && !categories.contains(slug)) categories.add(slug);
                }
            }
            item.categories = categories.toArray(new String[0]);

            ArrayList<String> loaders = new ArrayList<>();
            ArrayList<String> versions = new ArrayList<>();
            JsonArray indexes = GsonJsonUtils.getJsonArraySafe(data, "latestFilesIndexes");
            int indexCount = indexes == null ? 0 : indexes.size();
            long[] fileIds = new long[indexCount];
            String[] indexVersions = new String[indexCount];
            String[] indexLoaders = new String[indexCount];
            for(int i = 0; i < indexCount; i++) {
                JsonElement element = indexes.get(i);
                if(!element.isJsonObject()) continue;
                JsonObject index = element.getAsJsonObject();
                JsonElement fileId = index.get("fileId");
                if(fileId != null && !fileId.isJsonNull()) fileIds[i] = fileId.getAsLong();
                indexVersions[i] = GsonJsonUtils.getStringSafe(index, "gameVersion");
                indexLoaders[i] = loaderNameFor(GsonJsonUtils.getIntSafe(index, "modLoader", 0));
                if(indexVersions[i] != null && !versions.contains(indexVersions[i])) versions.add(indexVersions[i]);
                if(indexLoaders[i] != null && !loaders.contains(indexLoaders[i])) loaders.add(indexLoaders[i]);
            }
            item.cfIndexFileIds = fileIds;
            item.cfIndexGameVersions = indexVersions;
            item.cfIndexLoaders = indexLoaders;
            item.loaders = loaders.toArray(new String[0]);
            item.gameVersions = versions.toArray(new String[0]);
        } catch (Exception ignored) {}
    }

    @Override
    public ModDetail getModDetails(ModItem item) {
        return getModDetails(item, null, null);
    }

    public ModDetail getModDetails(ModItem item, String filterMcVersion) {
        return getModDetails(item, filterMcVersion, null);
    }

    /**
     * @param filterMcVersion only return files tagged with this MC version (e.g. "1.20.1")
     * @param filterLoader    only return files tagged with this loader (e.g. "fabric",
     *                        "forge", "quilt", "neoforge"). CurseForge doesn't split loader
     *                        into its own field on the file object — it's just another
     *                        string mixed into the same "gameVersions" array as the MC
     *                        version tags (e.g. ["1.20.1", "Fabric", "Client"]) — so without
     *                        this filter, files built for every loader are shown together.
     */
    public ModDetail getModDetails(ModItem item, String filterMcVersion, String filterLoader) {
        fillInMissingModItemData(item);
        // Short-circuit for restricted mods — no point fetching versions
        if (item.isRestricted) {
            return new ModDetail(item,
                    new String[]{"Blocked by the author!"},
                    new String[]{null},
                    new String[]{null},
                    new String[]{null});
        }
        ArrayList<JsonObject> allModDetails = new ArrayList<>();
        int index = 0;
        while(index != CURSEFORGE_PAGINATION_END_REACHED &&
                index != CURSEFORGE_PAGINATION_ERROR) {
            index = getPaginatedDetails(allModDetails, index, item.id);
        }
        if(index == CURSEFORGE_PAGINATION_ERROR) return null;

        // Filter by MC version if specified
        if (filterMcVersion != null && !filterMcVersion.isEmpty()) {
            ArrayList<JsonObject> filtered = new ArrayList<>();
            for (JsonObject v : allModDetails) {
                JsonArray gameVersions = v.getAsJsonArray("gameVersions");
                for (JsonElement el : gameVersions) {
                    if (filterMcVersion.equals(el.getAsString())) {
                        filtered.add(v);
                        break;
                    }
                }
            }
            allModDetails = filtered;
        }

        // Filter by loader if specified. Same "gameVersions" array, just matched
        // case-insensitively against the loader name instead of an MC version.
        if (filterLoader != null && !filterLoader.isEmpty()) {
            ArrayList<JsonObject> filtered = new ArrayList<>();
            for (JsonObject v : allModDetails) {
                JsonArray gameVersions = v.getAsJsonArray("gameVersions");
                for (JsonElement el : gameVersions) {
                    if (filterLoader.equalsIgnoreCase(el.getAsString())) {
                        filtered.add(v);
                        break;
                    }
                }
            }
            allModDetails = filtered;
        }

        int length = allModDetails.size();

        // Check if ALL versions have null downloadUrl (fully restricted mod)
        boolean allRestricted = length > 0;
        for (int i = 0; i < length; i++) {
            JsonElement url = allModDetails.get(i).get("downloadUrl");
            if (url != null && !url.isJsonNull()) {
                allRestricted = false;
                break;
            }
        }
        // No file matched the requested version/loader: that is "nothing compatible", not a
        // distribution block - callers treat null as "no files" and must not open the CF page.
        if (length == 0) return null;
        if (allRestricted) {
            // All versions restricted - return a ModDetail with one entry that signals this.
            // The version name shown in spinner makes it clear, tapping Install shows CF dialog.
            return new ModDetail(item,
                    new String[]{"Blocked by the author! By clicking the install button it will open the CurseForge page."},
                    new String[]{null},
                    new String[]{null},
                    new String[]{null});
        }

        String[] versionNames = new String[length];
        String[] versionIds = new String[length];
        String[] mcVersionNames = new String[length];
        String[] versionUrls = new String[length];
        String[] hashes = new String[length];
        ModDetail.Dependencies[][] dependencies = new ModDetail.Dependencies[length][];
        String[] versionTypes = new String[length];
        String[] versionDates = new String[length];
        String[][] versionLoaders = new String[length][];
        String[][] versionGameVersions = new String[length][];
        long[] versionFileSizes = new long[length];
        String[] versionFileNames = new String[length];
        for(int i = 0; i < allModDetails.size(); i++) {
            JsonObject modDetail = allModDetails.get(i);
            versionNames[i] = modDetail.get("displayName").getAsString();
            versionIds[i] = modDetail.get("id").getAsString();
            try {
                switch (GsonJsonUtils.getIntSafe(modDetail, "releaseType", 1)) {
                    case 2: versionTypes[i] = "beta"; break;
                    case 3: versionTypes[i] = "alpha"; break;
                    default: versionTypes[i] = "release"; break;
                }
                versionDates[i] = GsonJsonUtils.getStringSafe(modDetail, "fileDate");
                versionFileNames[i] = GsonJsonUtils.getStringSafe(modDetail, "fileName");
                JsonElement fileLength = modDetail.get("fileLength");
                if(fileLength != null && !fileLength.isJsonNull()) versionFileSizes[i] = fileLength.getAsLong();
                ArrayList<String> loaderList = new ArrayList<>();
                ArrayList<String> mcList = new ArrayList<>();
                JsonArray tags = modDetail.getAsJsonArray("gameVersions");
                if(tags != null) {
                    for(JsonElement tag : tags) {
                        String value = tag.getAsString();
                        if(sMcVersionPattern.matcher(value).matches()) mcList.add(value);
                        else {
                            String lower = value.toLowerCase(java.util.Locale.ROOT);
                            if(lower.equals("fabric") || lower.equals("forge") || lower.equals("quilt") || lower.equals("neoforge"))
                                loaderList.add(lower);
                        }
                    }
                }
                versionLoaders[i] = loaderList.toArray(new String[0]);
                versionGameVersions[i] = mcList.toArray(new String[0]);
            } catch (Exception ignored) {}
            JsonElement downloadUrl = modDetail.get("downloadUrl");
            if (downloadUrl == null || downloadUrl.isJsonNull()) {
                versionUrls[i] = null;
            } else {
                versionUrls[i] = downloadUrl.getAsString();
            }

            JsonArray gameVersions = modDetail.getAsJsonArray("gameVersions");
            try {
                JsonArray dependenciesJsonArray = modDetail.getAsJsonArray("dependencies");
                dependencies[i] = new ModDetail.Dependencies[dependenciesJsonArray.size()];
                for (int i1 = 0; i1 < dependenciesJsonArray.size(); ++i1) {
                    JsonObject obj = dependenciesJsonArray.get(i1).getAsJsonObject();
                    dependencies[i][i1] = new ModDetail.Dependencies(
                            GsonJsonUtils.getStringSafe(obj, "modId"),
                            null,
                            null, // These two are only present on modrinth
                            GsonJsonUtils.getStringSafe(obj, "relationType")
                    );
                }
            } catch (Exception ignored) {}
            for(JsonElement jsonElement : gameVersions) {
                String gameVersion = jsonElement.getAsString();
                if(!sMcVersionPattern.matcher(gameVersion).matches()) {
                    continue;
                }
                mcVersionNames[i] = gameVersion;
                break;
            }

            hashes[i] = getSha1FromModData(modDetail);
        }
        ModDetail detail = new ModDetail(item, versionNames, versionIds, mcVersionNames, versionUrls, hashes, dependencies);
        detail.versionTypes = versionTypes;
        detail.versionDates = versionDates;
        detail.versionLoaders = versionLoaders;
        detail.versionGameVersions = versionGameVersions;
        detail.versionFileSizes = versionFileSizes;
        detail.versionFileNames = versionFileNames;
        return detail;
    }

    private void fillInMissingModItemData(ModItem item) {
        if (!(item.title == null || item.description == null || item.imageUrl == null)) return;
        JsonObject response = mApiHandler.get(String.format("mods/%s", item.id), JsonObject.class);
        JsonObject data = GsonJsonUtils.getJsonObjectSafe(response, "data");
        if (data == null) return;
        if (item.title == null) {
            JsonElement title = data.get("name");
            item.title = title != null ? title.getAsString() : "";
        }
        if (item.description == null) {
            JsonElement description = data.get("summary");
            item.description = description != null ? description.getAsString() : "";
        }
        if (item.imageUrl == null) {
            JsonElement imageUrl = data.getAsJsonObject("logo").get("thumbnailUrl");
            item.imageUrl = imageUrl != null ? imageUrl.getAsString() : null;
        }
    }

    @Override
    public LoaderInstaller installModpack(ModDetail modDetail, int selectedVersion) throws IOException{
        //TODO considering only modpacks for now
        return ModpackInstaller.downloadModpack(modDetail, selectedVersion, this::installCurseforgeZip);
    }

    public LoaderInstaller installLocalModpack(String modpackName, File modpackFile, String icon) throws IOException {
        return ModpackInstaller.installModpack(modpackName, modpackName, modpackFile, icon, this::installCurseforgeZip);
    }

    private int getPaginatedDetails(ArrayList<JsonObject> objectList, int index, String modId) {
        HashMap<String, Object> params = new HashMap<>();
        params.put("index", index);
        params.put("pageSize", CURSEFORGE_PAGINATION_SIZE);

        JsonObject response = mApiHandler.get("mods/"+modId+"/files", params, JsonObject.class);
        JsonArray data = GsonJsonUtils.getJsonArraySafe(response, "data");
        Log.i("CurseforgeApi", "data...");
        if(data == null) return CURSEFORGE_PAGINATION_ERROR;
        Log.i("CurseforgeApi", "filtering...");
        for(int i = 0; i < data.size(); i++) {
            JsonObject fileInfo = data.get(i).getAsJsonObject();
            if(GsonJsonUtils.getBooleanSafe(fileInfo, "isServerPack", false)) continue;
            objectList.add(fileInfo);
        }
        Log.i("CurseforgeApi", "pag_end");
        if(data.size() < CURSEFORGE_PAGINATION_SIZE) {
            return CURSEFORGE_PAGINATION_END_REACHED; // we read the remainder! yay!
        }
        return index + data.size();
    }

    private LoaderInstaller installCurseforgeZip(File zipFile, File instanceDestination) throws IOException {
        try (ZipFile modpackZipFile = new ZipFile(zipFile)){
            CurseManifest curseManifest = Tools.GLOBAL_GSON.fromJson(
                    Tools.read(ZipUtils.getEntryStream(modpackZipFile, "manifest.json")),
                    CurseManifest.class);
            if(!verifyManifest(curseManifest)) {
                Log.i("CurseforgeApi","manifest verification failed");
                return null;
            }
            try {
                new CurseDownloader().start(curseManifest, instanceDestination);
            }catch (InterruptedException e) {
                throw new IOException("NIY: InterruptedException", e);
            }
            String overridesDir = "overrides";
            if(curseManifest.overrides != null) overridesDir = curseManifest.overrides;
            ZipUtils.zipExtract(modpackZipFile, overridesDir, instanceDestination);
            return createInfo(curseManifest.minecraft);
        }
    }

    private LoaderInstaller createInfo(CurseManifest.CurseMinecraft minecraft) {
        CurseManifest.CurseModLoader primaryModLoader = null;
        for(CurseManifest.CurseModLoader modLoader : minecraft.modLoaders) {
            if(modLoader.primary) {
                primaryModLoader = modLoader;
                break;
            }
        }
        if(primaryModLoader == null) primaryModLoader = minecraft.modLoaders[0];
        String modLoaderId = primaryModLoader.id;
        int dashIndex = modLoaderId.indexOf('-');
        String modLoaderName = modLoaderId.substring(0, dashIndex);
        String modLoaderVersion = modLoaderId.substring(dashIndex+1);
        Log.i("CurseforgeApi", modLoaderId + " " + modLoaderName + " "+modLoaderVersion);
        LoaderInstaller loaderInstaller;
        switch (modLoaderName) {
            case "forge":
                return new ForgelikeLoaderInstaller(ForgelikeUtils.FORGE_UTILS, minecraft.version, modLoaderVersion);
            case "fabric":
                return new FabriclikeLoaderInstaller(FabriclikeUtils.FABRIC_UTILS, minecraft.version, modLoaderVersion);
            case "neoforge":
                return new ForgelikeLoaderInstaller(ForgelikeUtils.NEOFORGE_UTILS, minecraft.version, modLoaderVersion);
            default:
                return null;
            //TODO: Quilt is also Forge? How does that work?
        }
    }

    private String getDownloadUrl(JsonObject fileMetadata) throws IOException {
        if(fileMetadata.get("modId").isJsonNull() || fileMetadata.get("id").isJsonNull()) throw new IOException("Bad metadata schema!");
        long projectID = fileMetadata.get("modId").getAsLong();
        long fileID = fileMetadata.get("id").getAsLong();

        // First try the official api endpoint
        JsonObject response = mApiHandler.get("mods/"+projectID+"/files/"+fileID+"/download-url", JsonObject.class);
        if (response != null && !response.get("data").isJsonNull())
            return response.get("data").getAsString();

        // Otherwise, fallback to building an edge link
        return String.format("https://edge.forgecdn.net/files/%s/%s/%s", fileID/1000, fileID % 1000, fileMetadata.get("fileName").getAsString());
    }

    private void checkRequiredFileFields(JsonObject fileMetadata) throws IOException {
        if(fileMetadata == null || fileMetadata.isJsonNull()) throw new IOException("File metadata is null!");
        boolean hasProjectId = fileMetadata.has("modId");
        boolean hasFileId = fileMetadata.has("id");
        boolean hasLength = fileMetadata.has("fileLength");
        if(!hasProjectId || !hasFileId || !hasLength) {
            StringBuilder builder = new StringBuilder().append("File metadata is mising the following fields:");
            if(!hasProjectId) builder.append(" modId");
            if(!hasFileId) builder.append(" id");
            if(!hasLength) builder.append(" fileLength");
            throw new IOException(builder.toString());
        }
    }

    private @Nullable JsonObject getFile(long projectID, long fileID) {
        JsonObject response = mApiHandler.get("mods/"+projectID+"/files/"+fileID, JsonObject.class);
        return GsonJsonUtils.getJsonObjectSafe(response, "data");
    }

    private String getSha1FromModData(@NonNull JsonObject object) {
        JsonArray hashes = GsonJsonUtils.getJsonArraySafe(object, "hashes");
        if(hashes == null) return null;
        for (JsonElement jsonElement : hashes) {
            // The sha1 = 1; md5 = 2;
            JsonObject jsonObject = GsonJsonUtils.getJsonObjectSafe(jsonElement);
            if(GsonJsonUtils.getIntSafe(
                    jsonObject,
                    "algo",
                    -1) == ALGO_SHA_1) {
                return GsonJsonUtils.getStringSafe(jsonObject, "value");
            }
        }
        return null;
    }

    private boolean verifyManifest(CurseManifest manifest) {
        if(!"minecraftModpack".equals(manifest.manifestType)) return false;
        if(manifest.manifestVersion != 1) return false;
        if(manifest.minecraft == null) return false;
        if(manifest.minecraft.version == null) return false;
        if(manifest.minecraft.modLoaders == null) return false;
        return manifest.minecraft.modLoaders.length >= 1;
    }

    static class CurseforgeSearchResult extends SearchResult {
        int previousOffset;
    }

    class CurseDownloader extends Downloader {

        public CurseDownloader() {
            super(ProgressLayout.INSTALL_MODPACK);
        }

        public void start(CurseManifest curseManifest, File instanceDestination) throws IOException, InterruptedException {
            ArrayList<AcquireableTaskMetadata> taskMetadatas = new ArrayList<>(curseManifest.files.length);
            for(final CurseManifest.CurseFile file : curseManifest.files) {
                taskMetadatas.add(new CurseTaskMetadata(file, instanceDestination));
            }
            runDownloads(taskMetadatas);
        }
    }

    class CurseTaskMetadata extends AcquireableTaskMetadata {
        private final CurseManifest.CurseFile mFile;
        private final File mInstanceDestination;

        public CurseTaskMetadata(CurseManifest.CurseFile mFile, File mInstanceDestination) {
            super(DownloadMirror.DOWNLOAD_CLASS_METADATA);
            this.mFile = mFile;
            this.mInstanceDestination = mInstanceDestination;
        }

        @Override
        public void acquireMetadata() throws IOException {
            JsonObject fileMetadata = getFile(mFile.projectID, mFile.fileID);
            checkRequiredFileFields(fileMetadata);
            String url = getDownloadUrl(fileMetadata);
            this.url = new URL(url);
            this.path = new File(mInstanceDestination, "mods/"+ URLDecoder.decode(FileUtils.getFileName(url),"UTF-8"));
            FileUtils.ensureParentDirectorySilently(this.path);
            this.sha1Hash = getSha1FromModData(fileMetadata);
            this.size = fileMetadata.get("fileLength").getAsLong();
        }
    }
}
