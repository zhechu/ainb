-- 🔴 qlzg_archive 必须清，而且它的残留比别的表更毒：
--    QlzgFileRetentionChecker 的第一支就是「扫全部仍在保留期内的归档行」，
--    而上一个用例留下的一行会把【这一个用例】里的文件也锁住 ——
--    表现是「某个断言『不该被锁』的用例莫名红了」，而红的原因在另一个文件里
DELETE FROM "qlzg_archive";
DELETE FROM "qlzg_provenance";
DELETE FROM "qlzg_report_version";
DELETE FROM "qlzg_report";
DELETE FROM "qlzg_calc_result";
DELETE FROM "qlzg_calculation";
DELETE FROM "qlzg_case_match";
DELETE FROM "qlzg_case_adjustment";
DELETE FROM "qlzg_case";
DELETE FROM "qlzg_case_source";
-- 🔴 qlzg_param 必须清：它是本模块第二张 tenant_id 可空的表，
--    漏下来的 tenant_id IS NULL 行对【每一个】测试都可见，
--    表现是「某个用例莫名多命中一行参数」，而那行是谁插的看不出来
DELETE FROM "qlzg_param";
DELETE FROM "qlzg_material";
-- 🔴 qlzg_template_version 必须清，而且要连 tenant_id = 0 的平台行一起清：
--    测试 #30 那一条要插 101 行，残留下来会让「第 101 版之后第 1 版还在」这个断言
--    数到上一个用例留下的行 —— 它照样绿，只是绿的不是这一版代码
DELETE FROM "qlzg_template_version";
DELETE FROM "qlzg_subject";
DELETE FROM "qlzg_project";
DELETE FROM "infra_file_usage_log";
