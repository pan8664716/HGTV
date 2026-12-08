// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.huangguo;

import org.json.JSONObject;
import org.junit.Assert;
import org.junit.Test;

public class HuangguoPluginTest {
    @Test
    public void descriptorUsesOfficialSourceWithHppFallback() {
        Assert.assertEquals("huangguo", HuangguoPlatform.DESCRIPTOR.getId());
        Assert.assertEquals("黄果短剧", HuangguoPlatform.DESCRIPTOR.getName());
        Assert.assertTrue(HuangguoPlatform.DESCRIPTOR.supports("playback"));
        Assert.assertTrue(HuangguoPlatform.DESCRIPTOR.supports("recommend"));
        Assert.assertTrue(HuangguoPlatform.DESCRIPTOR.supports("rank"));
        Assert.assertTrue(HuangguoPlatform.DESCRIPTOR.supports("hot_search"));
        Assert.assertFalse(HuangguoPlatform.DESCRIPTOR.supports("danmaku"));
    }

    @Test
    public void catalogTabsExposeBuiltInCategories() {
        HuangguoProvider provider = new HuangguoProvider(null);
        java.util.List<com.hgtv.star.content.api.CatalogTabDescriptor> tabs = provider.catalogTabs();
        Assert.assertEquals(4, tabs.size());
        Assert.assertEquals("", tabs.get(0).getCatalogId());
        Assert.assertEquals("ai-duanju", tabs.get(1).getCatalogId());
        Assert.assertEquals("ai-manju", tabs.get(2).getCatalogId());
        Assert.assertEquals("original", tabs.get(3).getCatalogId());
    }

    @Test
    public void edgeCryptoDerivesDistinctRequestAndResponseKeys() throws Exception {
        byte[] ikm = new byte[32];
        byte[] salt = new byte[32];
        for (int index = 0; index < 32; index++) {
            ikm[index] = (byte) index;
            salt[index] = (byte) (index + 1);
        }
        String base = "dx150-edge-v1\npublic\nsite\nkid\nsid";
        byte[] request = HgEdgeCrypto.derive(ikm, salt, base + "\nreq");
        byte[] response = HgEdgeCrypto.derive(ikm, salt, base + "\nres");
        Assert.assertEquals(32, request.length);
        Assert.assertEquals(32, response.length);
        Assert.assertFalse(java.util.Arrays.equals(request, response));
    }

    @Test
    public void aesGcmRoundTripMatchesCiphertextSize() throws Exception {
        byte[] key = new byte[32];
        for (int index = 0; index < 32; index++) key[index] = (byte) index;
        byte[] nonce = HgEdgeCrypto.buildNonce(7);
        byte[] aad = "dx150-edge-v1\npublic\nsite\nkid\nsid\nreq\n7\n1234567890".getBytes("UTF-8");
        byte[] plain = "{\"request\":{\"method\":\"GET\"}}".getBytes("UTF-8");
        byte[] sealed = HgEdgeCrypto.encrypt(key, nonce, aad, plain);
        Assert.assertEquals(plain.length + 16, sealed.length);
        byte[] opened = HgEdgeCrypto.decrypt(key, nonce, aad, sealed);
        Assert.assertArrayEquals(plain, opened);
    }

    @Test
    public void scopeForRoutesMatchesBrowserTable() {
        Assert.assertEquals("public", HgApiRuntime.scopeFor("GET", "/api/videos?page=1&size=3"));
        Assert.assertEquals("public", HgApiRuntime.scopeFor("GET", "/api/ranks/hot"));
        Assert.assertEquals("dynamic", HgApiRuntime.scopeFor("GET", "/api/home"));
        Assert.assertEquals("public", HgApiRuntime.scopeFor("GET", "/api/site/config"));
        Assert.assertEquals("dynamic", HgApiRuntime.scopeFor("GET", "/api/search?q=test"));
        Assert.assertEquals("dynamic", HgApiRuntime.scopeFor("GET", "/api/videos/117"));
        Assert.assertEquals("public", HgApiRuntime.scopeFor("GET", "/api/videos/117/related"));
        Assert.assertEquals("playback", HgApiRuntime.scopeFor("POST", "/api/videos/117/episodes/3/playback"));
    }

    @Test
    public void edgeCryptoRoundTripMatchesRawPointAndZeroNonce() throws Exception {
        java.security.KeyPair client = HgEdgeCrypto.generateKeyPair();
        byte[] rawClient = HgEdgeCrypto.exportRawPublicKey(client.getPublic());
        Assert.assertEquals(65, rawClient.length);
        Assert.assertEquals(0x04, rawClient[0]);

        java.security.KeyPair server = HgEdgeCrypto.generateKeyPair();
        byte[] rawServer = HgEdgeCrypto.exportRawPublicKey(server.getPublic());
        byte[] secretA = HgEdgeCrypto.sharedSecret(client.getPrivate(), rawServer);
        byte[] secretB = HgEdgeCrypto.sharedSecret(server.getPrivate(), rawClient);
        Assert.assertArrayEquals(secretA, secretB);

        byte[] zeroNonce = HgEdgeCrypto.buildNonce(42);
        Assert.assertEquals(12, zeroNonce.length);
        for (int i = 0; i < 8; i++) Assert.assertEquals(0, zeroNonce[i]);
        Assert.assertEquals(42, zeroNonce[11]);

        byte[] salt = new byte[32];
        java.util.Arrays.fill(salt, (byte) 7);
        JSONObject hello = new JSONObject()
                .put("kid", "kid1")
                .put("sid", "sid1234567890123456")
                .put("site", "huangguoai.com")
                .put("server_time", System.currentTimeMillis() / 1000L)
                .put("expires_at", System.currentTimeMillis() / 1000L + 300L)
                .put("salt", HgEdgeCrypto.encodeBase64Url(salt));
        HgEdgeCrypto.Session session = new HgEdgeCrypto.Session("public", hello, secretA);
        String callJson = HgEdgeCrypto.encryptRequest(session, new JSONObject().put("method", "GET").put("path", "/api/site/config"), null, 1);
        JSONObject callObj = new JSONObject(callJson);
        Assert.assertFalse(callObj.getString("ciphertext").contains("="));

        byte[] opened = HgEdgeCrypto.decrypt(
                session.keyReq,
                HgEdgeCrypto.buildNonce(1),
                (session.info + "\nreq\n1\n" + callObj.getLong("ts")).getBytes("UTF-8"),
                HgEdgeCrypto.decodeBase64Url(callObj.getString("ciphertext"))
        );
        Assert.assertEquals("/api/site/config", new JSONObject(new String(opened, "UTF-8")).getJSONObject("request").getString("path"));
    }

    @Test
    public void linesParsePublishScript() {
        String script = "var urls=[\"https://a.cc\",\"https://b.cc\"];"
                + "var subdomains=[\"sub1\",\"sub2\"];"
                + "var highSpeedUrls=[\"https://hs.cc\"];"
                + "var foreverUrls=[\"huangguoai.com\"];";
        java.util.List<String> rows = HgLines.parsePublishScript(script);
        Assert.assertTrue(rows.contains("https://a.cc"));
        Assert.assertTrue(rows.contains("https://b.cc"));
        Assert.assertTrue(rows.contains("https://hs.cc"));
        Assert.assertTrue(rows.contains("https://huangguoai.com"));
    }

    @Test
    public void linesParsePublishScriptSingleQuotedBareDomains() {
        String script = "var subdomains = [\n"
                + "    'thu',  // 清华大学 (Tsinghua)\n"
                + "    'pku',  // 北京大学\n"
                + "];\n"
                + "var emails = ['huangguoaiai@gmail.com'];\n"
                + "var urls=[\n"
                + "\t'dfyywnzli.cc/', \n"
                + "\t'yixwiihcd.cc/', \n"
                + "];\n"
                + "var otherUrls = [\n"
                + "\t'https://huangguoai.pages.dev',\n"
                + "];\n"
                + "var highSpeedUrls = [\n"
                + "    'https://d2f1636icqru0f.cloudfront.net/',\n"
                + "];\n"
                + "var foreverUrls = [\n"
                + "\t  'https://huangguoai.com',\n"
                + "];";
        java.util.List<String> rows = HgLines.parsePublishScript(script);
        Assert.assertTrue(rows.contains("https://dfyywnzli.cc"));
        Assert.assertTrue(rows.contains("https://thu.dfyywnzli.cc"));
        Assert.assertTrue(rows.contains("https://pku.yixwiihcd.cc"));
        Assert.assertTrue(rows.contains("https://d2f1636icqru0f.cloudfront.net"));
        Assert.assertTrue(rows.contains("https://huangguoai.com"));
        Assert.assertFalse(rows.contains("https://huangguoai.pages.dev"));
    }

    @Test
    public void modelsPageParsesListResponse() {
        JSONObject response = new JSONObject(
                "{\"status\":1,\"msg\":\"\",\"data\":{\"page\":1,\"size\":3,\"total\":10,\"pages\":4,"
                        + "\"items\":[{\"id\":12,\"title\":\"测试剧\",\"cover\":\"/a.jpg\",\"hot\":100,"
                        + "\"episode_count\":21,\"tags\":[\"都市\"]}]}}");
        HgApiModels models = new HgApiModels();
        models.setCdnBase("https://cdn.example.com");
        com.hgtv.star.content.api.MediaPage page = models.page(response);
        Assert.assertEquals(1, page.getItems().size());
        Assert.assertEquals("12", page.getItems().get(0).getId());
        Assert.assertEquals("测试剧", page.getItems().get(0).getTitle());
        Assert.assertEquals("https://cdn.example.com/a.jpg", page.getItems().get(0).getCover());
        Assert.assertTrue(page.hasMore());
    }

    @Test
    public void modelsDetailParsesEpisodes() {
        JSONObject response = new JSONObject(
                "{\"status\":1,\"msg\":\"\",\"data\":{\"id\":12,\"title\":\"测试剧\",\"cover\":\"/a.jpg\","
                        + "\"episodes\":[{\"ep_num\":1,\"title\":\"第1集\",\"duration\":207,\"status\":1}]}}");
        HgApiModels models = new HgApiModels();
        com.hgtv.star.content.api.MediaDetail detail = models.detail(response);
        Assert.assertNotNull(detail);
        Assert.assertEquals(1, detail.getEpisodes().size());
        Assert.assertEquals("1", detail.getEpisodes().get(0).getId());
        Assert.assertFalse(detail.getEpisodes().get(0).isLocked());
    }

    @Test
    public void modelsPlaybackParsesStreams() throws Exception {
        JSONObject response = new JSONObject(
                "{\"status\":1,\"msg\":\"\",\"data\":{\"id\":\"12\",\"ep\":1,"
                        + "\"streams\":{\"main\":\"https://a.m3u8\",\"hevc\":\"https://b.m3u8\",\"preview\":\"https://c.m3u8\"},"
                        + "\"cdn\":{\"authKey\":\"x-cdn-auth\",\"authValue\":\"abc\"},\"timestamp\":1796495214}}");
        HgApiModels models = new HgApiModels();
        com.hgtv.star.content.api.PlaybackSource source = models.playback(response, "12", "1", 0);
        Assert.assertEquals("https://a.m3u8", source.getUrl());
        Assert.assertTrue(source.isHls());
        Assert.assertEquals("abc", source.getHeaders().get("x-cdn-auth"));
    }

    @Test
    public void originalCatalogRoutesUseIsOriginalFlag() {
        com.hgtv.star.content.api.CatalogRequest tabReq = new com.hgtv.star.content.api.CatalogRequest(
                HuangguoPlatform.ID,
                "original",
                2,
                24,
                "",
                java.util.Collections.singletonMap("sort", "popular"),
                java.util.Collections.emptyMap()
        );
        Assert.assertEquals("/api/videos?page=2&size=24&is_original=1&sort=popular", HuangguoProvider.catalogPath(tabReq));

        com.hgtv.star.content.api.CatalogRequest catReq = new com.hgtv.star.content.api.CatalogRequest(
                HuangguoPlatform.ID,
                "ai-duanju",
                1,
                20,
                "",
                java.util.Collections.singletonMap("sort", "new"),
                java.util.Collections.emptyMap()
        );
        Assert.assertEquals("/api/videos/category/ai-duanju?page=1&size=20&sort=new", HuangguoProvider.catalogPath(catReq));
    }

    @Test
    public void decryptImageUnwrapsAesCbcCover() throws Exception {
        byte[] jpegHeader = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1};
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(
                javax.crypto.Cipher.ENCRYPT_MODE,
                new javax.crypto.spec.SecretKeySpec("f5d965df75336270".getBytes("UTF-8"), "AES"),
                new javax.crypto.spec.IvParameterSpec("97b60394abc2fbe1".getBytes("UTF-8"))
        );
        byte[] encrypted = cipher.doFinal(jpegHeader);
        HuangguoProvider provider = new HuangguoProvider(null);
        byte[] decrypted = provider.decryptImage("https://new2.adjykj.com/cover.jpg", encrypted);
        Assert.assertArrayEquals(jpegHeader, decrypted);
        Assert.assertSame(jpegHeader, provider.decryptImage("https://example.com/plain.jpg", jpegHeader));
    }

    @Test
    public void modelsHomeAndFiltersHandleBannersAndRetiredCategories() {
        JSONObject homeJson = new JSONObject(
                "{\"status\":1,\"msg\":\"\",\"data\":{"
                        + "\"banners\":[{\"id\":44,\"video_id\":17366,\"title\":\"\",\"image\":\"/b.jpg\",\"desc\":\"战国奇缘\\n详情\",\"score\":9.5}],"
                        + "\"featured\":[{\"id\":12,\"title\":\"精选剧\",\"cover\":\"/f.jpg\"}]"
                        + "}}");
        HgApiModels models = new HgApiModels();
        models.setCdnBase("https://cdn.example.com");
        java.util.List<com.hgtv.star.content.api.HomeSection> sections = models.sections(homeJson);
        Assert.assertEquals(2, sections.size());
        Assert.assertEquals("17366", sections.get(0).getItems().get(0).getId());
        Assert.assertEquals("战国奇缘", sections.get(0).getItems().get(0).getTitle());
        Assert.assertEquals("https://cdn.example.com/b.jpg", sections.get(0).getItems().get(0).getCover());

        JSONObject categories = new JSONObject(
                "{\"status\":1,\"data\":{\"items\":["
                        + "{\"route\":\"ai-mogai\",\"name\":\"AI魔改\"},"
                        + "{\"route\":\"ai-huanlian\",\"name\":\"AI换脸\"},"
                        + "{\"route\":\"ai-duanju\",\"name\":\"短剧\"}"
                        + "]}}");
        JSONObject sorts = new JSONObject("{\"status\":1,\"data\":{\"items\":[{\"route\":\"new\",\"name\":\"最新\"}]}}");
        java.util.List<com.hgtv.star.content.api.FilterRow> rows = models.filters(categories, sorts);
        Assert.assertEquals(2, rows.size());
        Assert.assertEquals(2, rows.get(0).getOptions().size());
        Assert.assertEquals("ai-duanju", rows.get(0).getOptions().get(0).getId());
        Assert.assertEquals("original", rows.get(0).getOptions().get(1).getId());
    }

    @Test
    public void hotTermsRelatedAndTopicsParseCorrectly() {
        JSONObject hotTags = new JSONObject("{\"status\":1,\"data\":{\"items\":["
                + "{\"name\":\"都市\",\"heat\":500},{\"name\":\"现代\",\"heat\":400},{\"name\":\"都市\",\"heat\":300}"
                + "]}}");
        Assert.assertEquals(java.util.Arrays.asList("都市", "现代"), HuangguoProvider.parseHotTerms(hotTags, 10));

        JSONObject hotWords = new JSONObject("{\"status\":1,\"data\":{\"items\":["
                + "{\"word\":\"战神\",\"heat\":100},"
                + "{\"word\":\"重生\",\"heat\":90},{\"word\":\"反转\",\"heat\":80},"
                + "{\"word\":\"虐恋\",\"heat\":70},{\"word\":\"悬疑\",\"heat\":60},"
                + "{\"word\":\"系统\",\"heat\":50},{\"word\":\"修仙\",\"heat\":40},"
                + "{\"word\":\"年代\",\"heat\":30},{\"word\":\"都市\",\"heat\":20},"
                + "{\"word\":\"甜宠\",\"heat\":10},{\"word\":\"豪门\",\"heat\":5}"
                + "]}}");
        Assert.assertEquals("战神", HuangguoProvider.parseHotTerms(hotWords, 5).get(0));
        java.util.List<String> toppedUp = HuangguoProvider.mergeHotTerms(10, hotTags, hotWords);
        Assert.assertEquals(10, toppedUp.size());
        Assert.assertEquals("都市", toppedUp.get(0));
        Assert.assertEquals("现代", toppedUp.get(1));

        HgApiModels models = new HgApiModels();
        models.setCdnBase("https://cdn.example.com");
        JSONObject relatedItemsJson = new JSONObject("{\"status\":1,\"data\":{\"items\":[{\"id\":88,\"title\":\"猜你喜欢剧\",\"cover\":\"/r.jpg\"}]}}");
        java.util.List<com.hgtv.star.content.api.MediaCard> related = models.related(relatedItemsJson);
        Assert.assertEquals(1, related.size());
        Assert.assertEquals("88", related.get(0).getId());
        Assert.assertEquals("https://cdn.example.com/r.jpg", related.get(0).getCover());

        JSONObject topicsJson = new JSONObject("{\"status\":1,\"data\":{\"items\":["
                + "{\"id\":27,\"slug\":\"huangguoduanjuyuanchuang\",\"title\":\"黄果短剧原创爆款专辑\",\"video_count\":14},"
                + "{\"id\":99,\"slug\":\"custom-new-topic\",\"title\":\"新增专题\",\"video_count\":5}"
                + "]}}");
        java.util.List<com.hgtv.star.content.api.RankDescriptor> topics = HuangguoProvider.parseTopics(topicsJson);
        Assert.assertEquals(2, topics.size());
        Assert.assertEquals("topic:huangguoduanjuyuanchuang", topics.get(0).getId());
        Assert.assertEquals("原创爆款", topics.get(0).getTitle());
        Assert.assertEquals("原创爆款", topics.get(0).getSubtitle());
        Assert.assertEquals("新增专题", topics.get(1).getTitle());

        HuangguoProvider provider = new HuangguoProvider(null);
        java.util.List<com.hgtv.star.content.api.RankDescriptor> allRanks = provider.ranks();
        Assert.assertTrue(allRanks.size() >= 15);
        Assert.assertEquals("hot", allRanks.get(0).getId());
        Assert.assertEquals("topic:huangguoduanjuyuanchuang", allRanks.get(3).getId());

        com.hgtv.star.content.api.RankRequest topicReq = new com.hgtv.star.content.api.RankRequest(
                HuangguoPlatform.ID, "topic:huangguoduanjuyuanchuang", 1, 20, "2", java.util.Collections.emptyMap());
        Assert.assertEquals("/api/topics/huangguoduanjuyuanchuang?page=2&size=20", HuangguoProvider.topicPath(topicReq));

        JSONObject topicVideosJson = new JSONObject("{\"items\":[{\"id\":51,\"title\":\"专辑剧\",\"cover\":\"/t.jpg\"}],\"pagination\":{\"page\":2,\"size\":20,\"total\":45,\"pages\":3}}");
        com.hgtv.star.content.api.MediaPage topicPage = models.pageFromData(topicVideosJson);
        Assert.assertEquals(1, topicPage.getItems().size());
        Assert.assertTrue(topicPage.hasMore());
        Assert.assertEquals("3", topicPage.getCursor());
    }
}
