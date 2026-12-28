package com.ca.attendance.log;

/** 日志分类共用于分页查询与保留策略。未识别的操作不自动清理。 */
public final class AuditKinds {
    private AuditKinds() {}

    public static final String LOGIN = """
        ((target_type='authentication' OR action_type='LOGIN') AND coalesce(reason,'')<>'身份确认失败')
        """;

    public static final String FAILED_ATTEMPT = """
        (target_type='authentication' AND coalesce(reason,'')<>'身份确认失败'
          AND action_type IN ('WEB_LOGIN_FAILURE','WEB_LOGIN_LOCKED','LOCAL_LOGIN_FAILURE',
                              'LOCAL_LOGIN_LOCKED','REMOTE_LOGIN_FAILURE','REMOTE_LOGIN_LOCKED'))
        """;

    // 仅在 4.0 读取时合并旧入口。原始日志和保留策略不变，旧登录没有会话关联。
    public static final String WEB_LOGS = """
        (SELECT id, created_at, operator_user_id, operator_student_no, operator_name,
                target_type, target_id, ip_address, user_agent, before_data, after_data,
                %s AS login_event, action_type='WEB_LOGIN_SUCCESS' AS tracks_session,
                CASE WHEN target_type='authentication' AND reason='身份确认失败' THEN 'VERIFY_FAILURE'
                     WHEN action_type IN ('LOGIN','LOCAL_LOGIN_SUCCESS','REMOTE_LOGIN_SUCCESS') THEN 'WEB_LOGIN_SUCCESS'
                     WHEN action_type IN ('LOCAL_LOGIN_FAILURE','REMOTE_LOGIN_FAILURE') THEN 'WEB_LOGIN_FAILURE'
                     WHEN action_type IN ('LOCAL_LOGIN_LOCKED','REMOTE_LOGIN_LOCKED') THEN 'WEB_LOGIN_LOCKED'
                     ELSE action_type END AS action_type,
                CASE WHEN target_type IN ('authentication','remote_auth') OR action_type='LOGIN' THEN
                    CASE reason WHEN '本机后台登录成功' THEN '登录成功'
                                WHEN '远程后台登录成功' THEN '登录成功'
                                WHEN '网页登录成功' THEN '登录成功'
                                WHEN '远程后台仅允许会长或管理员登录' THEN '当时该入口仅允许会长或管理员登录'
                                WHEN '当前账号不允许远程登录' THEN '当时该账号无登录权限'
                                ELSE reason END
                    ELSE reason END AS reason
         FROM operation_logs)
        """.formatted(LOGIN);

    public static final String SESSION = "(action_type='WEB_LOGOUT')";
    public static final String SECURITY = """
        (target_type IN ('verification','web_devices','maintenance_backups','web_updates')
        OR (target_type='authentication' AND reason='身份确认失败')
        OR (action_type='UPDATE_WEB_SETTING' AND reason IN ('web.security','web.maintenance'))
        OR action_type IN ('VERIFY_PASSWORD','VERIFY_FAILURE','VERIFY_LOCKED','CHANGE_PASSWORD','RESET_PASSWORD',
          'UNLOCK_USER','REVOKE_SESSION','CREATE_USER','DELETE_USER','BULK_UPDATE_USER_STATUS',
          'INITIALIZE_SYSTEM','DEVICE_LIMIT','CREATE_BACKUP','RESTORE_BACKUP','DELETE_BACKUP','DOWNLOAD_BACKUP',
          'IMPORT_USERS','IMPORT_DUTY_SCHEDULES','IMPORT_TRAINING_PARTICIPANTS',
          'EXPORT_DATA','EXPORT_CUSTOM_DATA','PRUNE_LOGS','RESTORE','EXPORT')
        OR (action_type='UPDATE_USER' AND CASE WHEN json_valid(before_data) AND json_valid(after_data)
              THEN json_extract(before_data,'$.role') IS NOT json_extract(after_data,'$.role')
                OR json_extract(before_data,'$.status') IS NOT json_extract(after_data,'$.status')
              ELSE 1 END))
        """;
    public static final String BUSINESS_EXPIRABLE = """
        action_type IN ('UPDATE_PROFILE','PERSONAL_PREFERENCES','CREATE_DUTY_SCHEDULE','UPDATE_DUTY_SCHEDULE',
          'ARCHIVE_DUTY_SCHEDULE','REVIEW_ATTENDANCE','MANUAL_CREATE_ATTENDANCE','BULK_REVIEW_ATTENDANCE',
          'MANUAL_UPDATE_ATTENDANCE','DELETE_ATTENDANCE_RECORD','CREATE_TRAINING','UPDATE_TRAINING',
          'ARCHIVE_TRAINING','DELETE_TRAINING','CREATE_TRAINING_PARTICIPANT','UPDATE_TRAINING_PARTICIPANT',
          'DELETE_TRAINING_PARTICIPANT','TRAINING_DURATION_OVERRIDE','CREATE_REPAIR_CASE','UPDATE_REPAIR_CASE',
          'DELETE_REPAIR_CASE','RESTORE_REPAIR_CASE','PURGE_REPAIR_CASE','KIOSK_CHECK_IN','KIOSK_CHECK_OUT',
          'KIOSK_TRAINING','CREATE_ANNOUNCEMENT','UPDATE_ANNOUNCEMENT','WITHDRAW_ANNOUNCEMENT','DELETE_ANNOUNCEMENT')
        """;
}
