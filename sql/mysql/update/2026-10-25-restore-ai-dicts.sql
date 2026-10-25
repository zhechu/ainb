-- =============================================================================
-- 恢复被删的 AI 模块数据字典：1 个分组 + 11 个字典类型 + 64 条字典数据
-- =============================================================================
-- 【为什么要这个脚本】
--   实测（2026-10-25）当前库 ainb-professional-init 里 system_dict_type /
--   system_dict_data 的 ai_* 记录数为 0（不是软删，是行都没有）。
--   而前端 src/utils/dict.ts:359-369 声明了 11 个 AI_* 常量，且每一个都有活跃使用点：
--     ai_platform        → ModelForm.vue:13、model/index.vue:39,91、apiKey/index.vue:30,82、
--                          ApiKeyForm.vue:13、image/manager/index.vue:31,110、write/manager/index.vue:51,92
--     ai_model_type      → ModelForm.vue:28、model/index.vue:96
--     ai_image_status    → image/manager/index.vue:46,116
--     ai_music_status    → music/manager/index.vue:45,112
--     ai_generate_mode   → music/manager/index.vue:60,152
--     ai_write_type      → write/manager/index.vue:36,87
--     ai_write_length    → write/manager/index.vue:107、write/index/components/Left.vue:87
--     ai_write_format    → write/manager/index.vue:112、write/index/components/Left.vue:89
--     ai_write_tone      → write/manager/index.vue:117、write/index/components/Left.vue:91
--     ai_write_language  → write/manager/index.vue:122、write/index/components/Left.vue:93
--     ai_mcp_client_name → chatRole/ChatRoleForm.vue:53
--
--   后果不是「少个标签」：ModelForm.vue 的「所属平台」「模型类型」两个下拉直接空，
--   而这两个字段前端标了必填、后端 AiModelSaveReqVO:44,50 上还有
--   @InEnum(AiPlatformEnum.class) / @InEnum(AiModelTypeEnum.class) ——
--   新增与编辑 AI 模型的表单根本提交不了（选不出值 → 必填校验过不去）。
--   列表页那几个 dict-tag 则退化成显示裸值（TongYi 而不是「通义千问」）。
--
-- 【取值来源】
--   全部逐字取自本地历史库 ruoyi-vue-v1。这两张表的 schema 与当前库逐列一致
--   （已核对：都有 parent_id / node_type / sort / tree_enable / cache_mode / tree_level / id_path），
--   所以可以直接搬。INSERT 语句是用查询从历史库生成的，不是手抄 —— 64 条手抄必错。
--
-- 【刻意比历史多补的 2 条】
--   ai_platform 历史 dump 只有 19 条，而后端 AiPlatformEnum 有 21 项：
--   缺 StepFun（阶跃星辰，枚举 :31）与 Grok（枚举 :44）。补上，
--   否则出现「后端 @InEnum 允许入库、界面却选不出来」的单向门。
--   🔴 但不改历史那 19 条的 label / value / sort：sort 有重复（1 和 2 各两条）
--   是上游本来就有的，重排会改变现有下拉顺序 —— 那就不叫「找回来」了。
--
-- 🔴 幂等：可安全重复执行
--   这两张表没有任何唯一键（只有 PRIMARY(id) 加两个普通索引），所以
--   INSERT IGNORE / ON DUPLICATE KEY 一律无效，只会插出重复行。
--   每条都用 WHERE NOT EXISTS（按业务键查）守：字典类型按 type，字典数据按 dict_type + value。
--   判重一律带 deleted = 0：被软删过的行不算存在，重跑会补一条新的 —— 这是想要的。
--
-- 🔴 与其它 update/ 脚本没有依赖关系，可单独执行、可任意顺序执行。
--
-- 🔴 执行完必须清 Redis 的字典缓存，重启后端【没有用】
--   字典缓存只有一层，在 Redis 里，不在进程内存：
--     system:dict:data_cache  全量启用字典的 JSON（含产生它时的 version）
--     system:dict:version     版本号，String
--   DictDataServiceImpl#getDictDataCache 的命中条件是「缓存里的 version == Redis 里的 version」。
--   而 version 只由 DictCacheRedisDAO#clear() 递增，clear() 只在【走 Service 的写操作】里被调用 ——
--   本脚本是直接 INSERT，绕过了 Service，所以缓存既没被删、版本也没变，重启后端只是把
--   进程内的东西清了个寂寞（本来就没有）。
--   实测（2026-10-25）：重启后 /system/dict-data/list-all-simple 仍返回 288 条、ai_* 为 0；
--   执行下面两条之后立刻变成 352 条、ai_* 64 条（ai_platform 21 / ai_model_type 6）。
--
--     redis-cli -n 0 DEL system:dict:data_cache
--     redis-cli -n 0 INCR system:dict:version
--
--   顺序不能反：先删缓存再自增版本。反过来的话会出现「版本已变、缓存还是旧的，
--   而那份旧缓存携带的正是自增后的新版本号」，前端比对一致就再也不刷了。
--   理由见 DictCacheRedisDAO#clear() 的注释。
--   （等价做法：在管理后台随便改一次任意字典再改回去，走的也是 clear()。）
--
--   不清缓存的表现是「脚本没生效」，然后就有人会再跑一遍脚本、开始怀疑脚本有 bug。
--   脚本本身是幂等的，重跑不会插重复行 —— 但也不会让接口开始下发新字典。
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 0. AI 分组（node_type=1）。历史库里它是 id 384，当前库的分组 id 是 345/369/370/371，
--    对不上号，所以不写死 id：先插，再用会话变量把真实 id 取出来给下面 11 条当 parent_id。
-- -----------------------------------------------------------------------------
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`)
SELECT 0, 'AI 大模型', 'group_ai', 0, '按模块自动归类', 1, 19, 0, 1 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'group_ai' AND x.`deleted` = 0);

SET @group_ai_id := (SELECT `id` FROM `system_dict_type` WHERE `type` = 'group_ai' AND `deleted` = 0 LIMIT 1);

-- -----------------------------------------------------------------------------
-- 1. 字典类型（11 条），全部挂在 @group_ai_id 下
-- -----------------------------------------------------------------------------
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, 'AI 模型平台', 'ai_platform', 0, '', 2, 87, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_platform' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, 'AI 绘画状态', 'ai_image_status', 0, '', 2, 88, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_image_status' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, 'AI 音乐状态', 'ai_music_status', 0, '', 2, 89, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_music_status' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, 'AI 音乐生成模式', 'ai_generate_mode', 0, '', 2, 90, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_generate_mode' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, '写作语气', 'ai_write_tone', 0, '', 2, 91, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_write_tone' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, '写作语言', 'ai_write_language', 0, '', 2, 92, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_write_language' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, '写作长度', 'ai_write_length', 0, '', 2, 93, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_write_length' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, '写作格式', 'ai_write_format', 0, '', 2, 94, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_write_format' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, 'AI 写作类型', 'ai_write_type', 0, '', 2, 95, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_write_type' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, 'AI 模型类型', 'ai_model_type', 0, '', 2, 97, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_model_type' AND x.`deleted` = 0);
INSERT INTO `system_dict_type` (`parent_id`,`name`,`type`,`status`,`remark`,`node_type`,`sort`,`tree_enable`,`cache_mode`) SELECT @group_ai_id, 'AI MCP 客户端名字', 'ai_mcp_client_name', 0, '', 2, 114, 0, 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_type` x WHERE x.`type` = 'ai_mcp_client_name' AND x.`deleted` = 0);

-- -----------------------------------------------------------------------------
-- 2. 字典数据（历史库原样 62 条，按字典类型分组、组内按 sort）
-- -----------------------------------------------------------------------------
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, 'OpenAI', 'OpenAI', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'OpenAI' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, 'OpenAI 微软', 'AzureOpenAI', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'AzureOpenAI' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, 'Ollama', 'Ollama', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'Ollama' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, 'Anthropic', 'Anthropic', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'Anthropic' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, '谷歌 Gemini', 'Gemini', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'Gemini' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 3, '文心一言', 'YiYan', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'YiYan' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 4, '讯飞星火', 'XingHuo', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'XingHuo' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 5, '通义千问', 'TongYi', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'TongYi' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 6, 'StableDiffusion', 'StableDiffusion', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'StableDiffusion' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 7, 'Midjourney', 'Midjourney', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'Midjourney' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 8, 'Suno', 'Suno', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'Suno' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 9, 'DeepSeek', 'DeepSeek', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'DeepSeek' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 10, '字节豆包', 'DouBao', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'DouBao' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 11, '腾讯混元', 'HunYuan', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'HunYuan' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 12, '硅基流动', 'SiliconFlow', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'SiliconFlow' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 13, '智谱', 'ZhiPu', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'ZhiPu' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 14, 'MiniMax', 'MiniMax', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'MiniMax' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 15, '月之暗面', 'Moonshot', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'Moonshot' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 16, '百川智能', 'BaiChuan', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'BaiChuan' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, '聊天', '1', 'ai_model_type', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_model_type' AND x.`value` = '1' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, '图像', '2', 'ai_model_type', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_model_type' AND x.`value` = '2' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 3, '音频', '3', 'ai_model_type', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_model_type' AND x.`value` = '3' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 4, '视频', '4', 'ai_model_type', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_model_type' AND x.`value` = '4' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 5, '向量', '5', 'ai_model_type', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_model_type' AND x.`value` = '5' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 6, '重排', '6', 'ai_model_type', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_model_type' AND x.`value` = '6' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 10, '进行中', '10', 'ai_image_status', 0, 'primary', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_image_status' AND x.`value` = '10' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 20, '已完成', '20', 'ai_image_status', 0, 'success', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_image_status' AND x.`value` = '20' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 30, '已失败', '30', 'ai_image_status', 0, 'warning', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_image_status' AND x.`value` = '30' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, '歌词模式', '1', 'ai_generate_mode', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_generate_mode' AND x.`value` = '1' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, '描述模式', '2', 'ai_generate_mode', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_generate_mode' AND x.`value` = '2' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 10, '进行中', '10', 'ai_music_status', 0, 'primary', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_music_status' AND x.`value` = '10' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 20, '已完成', '20', 'ai_music_status', 0, 'success', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_music_status' AND x.`value` = '20' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 30, '已失败', '30', 'ai_music_status', 0, 'danger', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_music_status' AND x.`value` = '30' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, '撰写', '1', 'ai_write_type', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_type' AND x.`value` = '1' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, '回复', '2', 'ai_write_type', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_type' AND x.`value` = '2' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, '自动', '1', 'ai_write_length', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_length' AND x.`value` = '1' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, '短', '2', 'ai_write_length', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_length' AND x.`value` = '2' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 3, '中等', '3', 'ai_write_length', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_length' AND x.`value` = '3' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 4, '长', '4', 'ai_write_length', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_length' AND x.`value` = '4' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, '自动', '1', 'ai_write_format', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_format' AND x.`value` = '1' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, '电子邮件', '2', 'ai_write_format', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_format' AND x.`value` = '2' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 3, '消息', '3', 'ai_write_format', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_format' AND x.`value` = '3' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 4, '评论', '4', 'ai_write_format', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_format' AND x.`value` = '4' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 5, '段落', '5', 'ai_write_format', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_format' AND x.`value` = '5' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 6, '文章', '6', 'ai_write_format', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_format' AND x.`value` = '6' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 7, '博客文章', '7', 'ai_write_format', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_format' AND x.`value` = '7' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 8, '想法', '8', 'ai_write_format', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_format' AND x.`value` = '8' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 9, '大纲', '9', 'ai_write_format', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_format' AND x.`value` = '9' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, '自动', '1', 'ai_write_tone', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_tone' AND x.`value` = '1' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, '友善', '2', 'ai_write_tone', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_tone' AND x.`value` = '2' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 3, '随意', '3', 'ai_write_tone', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_tone' AND x.`value` = '3' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 4, '友好', '4', 'ai_write_tone', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_tone' AND x.`value` = '4' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 5, '专业', '5', 'ai_write_tone', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_tone' AND x.`value` = '5' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 6, '诙谐', '6', 'ai_write_tone', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_tone' AND x.`value` = '6' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 7, '有趣', '7', 'ai_write_tone', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_tone' AND x.`value` = '7' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 8, '正式', '8', 'ai_write_tone', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_tone' AND x.`value` = '8' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, '自动', '1', 'ai_write_language', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_language' AND x.`value` = '1' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 2, '中文', '2', 'ai_write_language', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_language' AND x.`value` = '2' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 3, '英文', '3', 'ai_write_language', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_language' AND x.`value` = '3' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 4, '韩语', '4', 'ai_write_language', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_language' AND x.`value` = '4' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 5, '日语', '5', 'ai_write_language', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_write_language' AND x.`value` = '5' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 1, '文件系统', 'filesystem', 'ai_mcp_client_name', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_mcp_client_name' AND x.`value` = 'filesystem' AND x.`deleted` = 0);

-- -----------------------------------------------------------------------------
-- 3. 补 AiPlatformEnum 有、历史 dump 没有的 2 个平台
--    sort 接在历史最大值（BaiChuan=16）之后，不插到中间去挤别人的位置
-- -----------------------------------------------------------------------------
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 17, '阶跃星辰', 'StepFun', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'StepFun' AND x.`deleted` = 0);
INSERT INTO `system_dict_data` (`parent_id`,`sort`,`label`,`value`,`dict_type`,`status`,`color_type`,`css_class`,`remark`,`tree_level`) SELECT 0, 18, 'Grok', 'Grok', 'ai_platform', 0, '', '', '', 1 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `system_dict_data` x WHERE x.`dict_type` = 'ai_platform' AND x.`value` = 'Grok' AND x.`deleted` = 0);

-- -----------------------------------------------------------------------------
-- 4. 补 id_path。这张表的 id_path 是「含自身的祖先路径」，形如 ,16, ，
--    而它依赖自增出来的 id，插入时拿不到，只能事后 UPDATE。
--    库里现有行（例：common_status 的 16/17）全都是这个形态，留空会和它们不一致。
--    🔴 只补空的：已有值的行一律不碰，重复执行时本句影响 0 行。
-- -----------------------------------------------------------------------------
UPDATE `system_dict_data`
SET `id_path` = CONCAT(',', `id`, ',')
WHERE `dict_type` LIKE 'ai\_%'
  AND `deleted` = 0
  AND (`id_path` = '' OR `id_path` IS NULL);

-- -----------------------------------------------------------------------------
-- 5. 自检。期望：group_ai 1 行 / 字典类型 11 行 / ai_platform 21 条 / ai_model_type 6 条 /
--    字典数据合计 64 条 / id_path 空值 0 行。
-- -----------------------------------------------------------------------------
SELECT '分组 group_ai' AS 检查项, COUNT(*) AS 实际值, 1 AS 期望值
FROM `system_dict_type` WHERE `type` = 'group_ai' AND `deleted` = 0
UNION ALL
SELECT '字典类型（ai_*）', COUNT(*), 11
FROM `system_dict_type` WHERE `type` LIKE 'ai\_%' AND `node_type` = 2 AND `deleted` = 0
UNION ALL
SELECT '字典数据 ai_platform', COUNT(*), 21
FROM `system_dict_data` WHERE `dict_type` = 'ai_platform' AND `deleted` = 0
UNION ALL
SELECT '字典数据 ai_model_type', COUNT(*), 6
FROM `system_dict_data` WHERE `dict_type` = 'ai_model_type' AND `deleted` = 0
UNION ALL
SELECT '字典数据合计（ai_*）', COUNT(*), 64
FROM `system_dict_data` WHERE `dict_type` LIKE 'ai\_%' AND `deleted` = 0
UNION ALL
SELECT 'id_path 仍为空的行', COUNT(*), 0
FROM `system_dict_data` WHERE `dict_type` LIKE 'ai\_%' AND `deleted` = 0 AND (`id_path` = '' OR `id_path` IS NULL);

-- -----------------------------------------------------------------------------
-- 6. 🔴 这一节必须返回 0 行。它把 ai_platform 的 value 集合与 AiPlatformEnum 的 21 项做差集，
--    任何一边漂移（枚举加了平台但字典没加 / 字典写错了 value）都会在这里露出来。
--    21 项逐个抄自 AiPlatformEnum.java:20-44，不是猜的。
--
--    🔴 比较一律用 BINARY，不用裸 =：本表的列是 utf8mb4_unicode_ci，而下面那个
--    UNION ALL 派生表的列跟连接默认排序规则走（MySQL 8 默认 utf8mb4_0900_ai_ci），
--    两边都是 IMPLICIT，裸 = 会直接 ERROR 1267 Illegal mix of collations ——
--    自检语句自己炸掉，而前面的 INSERT 已经生效了，那是最坏的组合（看着像脚本失败，其实数据是对的）。
--    BINARY 转成二进制串比较，与排序规则无关；顺带还是大小写敏感的，
--    而平台标识本来就区分大小写（TongYi / OpenAI / AzureOpenAI）。
-- -----------------------------------------------------------------------------
SELECT e.platform AS 枚举里有但字典里没有的平台
FROM (
    SELECT 'TongYi' AS platform UNION ALL SELECT 'YiYan' UNION ALL SELECT 'DeepSeek'
    UNION ALL SELECT 'ZhiPu' UNION ALL SELECT 'XingHuo' UNION ALL SELECT 'DouBao'
    UNION ALL SELECT 'HunYuan' UNION ALL SELECT 'SiliconFlow' UNION ALL SELECT 'MiniMax'
    UNION ALL SELECT 'Moonshot' UNION ALL SELECT 'BaiChuan' UNION ALL SELECT 'StepFun'
    UNION ALL SELECT 'OpenAI' UNION ALL SELECT 'AzureOpenAI' UNION ALL SELECT 'Anthropic'
    UNION ALL SELECT 'Gemini' UNION ALL SELECT 'Ollama' UNION ALL SELECT 'StableDiffusion'
    UNION ALL SELECT 'Midjourney' UNION ALL SELECT 'Suno' UNION ALL SELECT 'Grok'
) e
LEFT JOIN `system_dict_data` d
       ON d.`dict_type` = 'ai_platform' AND BINARY d.`value` = BINARY e.platform AND d.`deleted` = 0
WHERE d.`id` IS NULL;

-- 同理：ai_model_type 必须与 AiModelTypeEnum 的 6 项完全对上（枚举 :18-23，值是数字）
SELECT CAST(e.type AS CHAR) AS 枚举里有但字典里没有的模型类型
FROM (
    SELECT 1 AS type UNION ALL SELECT 2 UNION ALL SELECT 3
    UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6
) e
LEFT JOIN `system_dict_data` d
       ON d.`dict_type` = 'ai_model_type' AND BINARY d.`value` = BINARY CAST(e.type AS CHAR) AND d.`deleted` = 0
WHERE d.`id` IS NULL;

-- -----------------------------------------------------------------------------
-- 7. 把「下一步」打在结果里，而不是只写在头部注释里。
--    数据落库不等于生效：字典缓存只在 Redis，重启后端【没有用】，详见头部。
-- -----------------------------------------------------------------------------
SELECT '下一步' AS 步骤,
       'redis-cli -n 0 DEL system:dict:data_cache && redis-cli -n 0 INCR system:dict:version' AS 命令,
       '顺序不能反；不做这一步，/system/dict-data/list-all-simple 下发的还是旧的 288 条、ai_* 为 0' AS 说明;
