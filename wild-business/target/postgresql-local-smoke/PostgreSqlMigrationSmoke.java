import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.zzzlew.domain.entity.AuditLog;
import com.zzzlew.domain.entity.Blueprint;
import com.zzzlew.domain.entity.ConversationSession;
import com.zzzlew.mapper.AgentTurnMapper;
import com.zzzlew.mapper.AuditLogMapper;
import com.zzzlew.mapper.BlueprintMapper;
import com.zzzlew.mapper.ConversationMessageMapper;
import com.zzzlew.mapper.SessionMapper;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.logging.nologging.NoLoggingImpl;
import org.apache.ibatis.session.SqlSession;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.sql.SQLException;

public class PostgreSqlMigrationSmoke {
    public static void main(String[] args) throws Exception {
        String url = "jdbc:postgresql://127.0.0.1:" + args[0] + "/postgres?sslmode=disable&connectTimeout=3&socketTimeout=10";
        var factoryBean = new MybatisSqlSessionFactoryBean();
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setLogImpl(NoLoggingImpl.class);
        factoryBean.setConfiguration(configuration);
        factoryBean.setDataSource(new UnpooledDataSource("org.postgresql.Driver", url, "postgres", ""));
        factoryBean.setTypeHandlersPackage("com.zzzlew.mapper.typehandler");
        factoryBean.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath*:/mapper/*.xml"));
        var factory = factoryBean.getObject();
        configuration.addMapper(AgentTurnMapper.class);
        configuration.addMapper(ConversationMessageMapper.class);
        try (SqlSession session = factory.openSession(true)) {
            try (var statement = session.getConnection().prepareStatement("""
                    INSERT INTO audit_logs (id, actor_id, actor_name, action, details, created_at)
                    VALUES ('probe-old', 'probe', 'probe', 'blueprint.view', ?, 0)
                    """)) {
                statement.setString(1, "{}");
                try {
                    statement.executeUpdate();
                    throw new AssertionError("Expected PostgreSQL to reject a VARCHAR parameter for audit JSON");
                } catch (SQLException error) {
                    require("42804".equals(error.getSQLState()), "Old audit parameter SQLSTATE " + error.getSQLState());
                    System.out.println("Reproduced old audit binding SQLSTATE 42804");
                }
            }

            var blueprints = session.getMapper(BlueprintMapper.class);
            var audit = session.getMapper(AuditLogMapper.class);
            String filename = blueprints.listSummaries(false).get(0).getFilename();
            var blueprint = blueprints.selectById(filename);
            require(blueprint.getBlueprintJson().contains("\"geometry\""), "Read imported blueprint");
            AuditLog log = new AuditLog();
            log.setId("migration-smoke-audit");
            log.setActorId("migration-smoke");
            log.setActorName("migration-smoke");
            log.setAction("blueprint.view");
            log.setResource(filename);
            log.setDetails("{}");
            log.setCreatedAt(1L);
            require(audit.insert(log) == 1 && "{}".equals(audit.selectById(log.getId()).getDetails()),
                    "Read followed by audit JSON insert");
            require(audit.count(new AuditLogMapper.Filter(null, null, "migration-smoke", null, null, false, 0L, 10)) == 1,
                    "Audit search");

            var sessions = session.getMapper(SessionMapper.class);
            ConversationSession conversation = new ConversationSession();
            conversation.setSessionId("session_migration_smoke");
            conversation.setMetadataJson("{\"name\":\"migration-smoke\"}");
            conversation.setCreatedAt(7L);
            conversation.setUpdatedAt(7L);
            sessions.ensure(conversation);
            sessions.ensure(conversation);
            require(sessions.listSummaries(new SessionMapper.Filter(false, 25, null, null, "migration-smoke", null))
                    .stream().anyMatch(row -> conversation.getSessionId().equals(row.getSessionId())), "Session name search");
            require(sessions.update(null, Wrappers.<ConversationSession>lambdaUpdate()
                    .eq(ConversationSession::getSessionId, conversation.getSessionId())
                    .set(ConversationSession::getMetadataJson, "{\"name\":\"changed\"}", "jdbcType=OTHER")) == 1,
                    "Update session JSON");

            var messages = session.getMapper(ConversationMessageMapper.class);
            messages.insert(conversation.getSessionId(), "message-smoke", 0, "{\"content\":\"sample\"}");
            require(messages.listJson(conversation.getSessionId()).size() == 1, "Message JSON round trip");
            var turns = session.getMapper(AgentTurnMapper.class);
            turns.insert(conversation.getSessionId(), "turn-smoke", 0, "{\"status\":\"completed\"}");
            require(turns.listJson(conversation.getSessionId()).size() == 1, "Turn JSON round trip");

            Blueprint newBlueprint = new Blueprint();
            newBlueprint.setFilename("migration-smoke.wild");
            newBlueprint.setSessionId(conversation.getSessionId());
            newBlueprint.setName("migration-smoke");
            newBlueprint.setBlueprintJson("{\"meta\":{},\"geometry\":{}}");
            newBlueprint.setElementsCount(0);
            newBlueprint.setComponentsCount(0);
            newBlueprint.setLocked(false);
            newBlueprint.setCreatedAt(7L);
            newBlueprint.setUpdatedAt(7L);
            require(blueprints.insert(newBlueprint) == 1, "Insert blueprint JSON and boolean");
            require(blueprints.adminCount(new BlueprintMapper.Filter("migration-smoke", false, null, 0L, 10)) == 1,
                    "Blueprint search with boolean filter");
            require(blueprints.update(null, Wrappers.<Blueprint>lambdaUpdate()
                    .eq(Blueprint::getFilename, newBlueprint.getFilename())
                    .set(Blueprint::getBlueprintJson, "{\"meta\":{\"name\":\"changed\"},\"geometry\":{}}", "jdbcType=OTHER")
                    .set(Blueprint::getLocked, true)) == 1, "Update blueprint JSON and boolean");
            require(newBlueprint.getFilename().equals(blueprints.lockedFilename(conversation.getSessionId())),
                    "Lookup locked blueprint");
            System.out.println("PostgreSQL mapper smoke passed: blueprint read and audit, session search, JSON writes and boolean lock");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}