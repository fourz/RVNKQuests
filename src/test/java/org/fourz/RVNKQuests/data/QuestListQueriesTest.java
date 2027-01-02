package org.fourz.RVNKQuests.data;

import org.fourz.RVNKQuests.RVNKQuests;
import org.fourz.RVNKQuests.data.dto.ObjectiveDTO;
import org.fourz.RVNKQuests.data.dto.QuestDTO;
import org.fourz.RVNKQuests.data.dto.RewardDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The quest list is read with a fixed number of queries (fourz/Ravenkaft-Dev#2888). Before, each
 * quest cost two more queries, and the list route took about 8 s for 77 quests on a remote database.
 * The result must be the same as the per-quest read: each quest gets only its own journal rows and
 * rewards, in sort_order and reward_id order.
 */
@DisplayName("Quest list: a fixed number of queries (#2888)")
class QuestListQueriesTest {

    private Connection keepOpen;
    private ExecutorService executor;
    private QuestRepositoryImpl repository;
    private final AtomicInteger statements = new AtomicInteger();

    @BeforeEach
    void setUp() throws Exception {
        String url = "jdbc:h2:mem:questlist" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        keepOpen = DriverManager.getConnection(url);
        try (Statement st = keepOpen.createStatement()) {
            st.execute("CREATE TABLE quest_definitions (quest_id VARCHAR(64) PRIMARY KEY, name VARCHAR(128),"
                + " description VARCHAR(512), category VARCHAR(64), repeatable BOOLEAN, cooldown_minutes INT,"
                + " prerequisites VARCHAR(512), metadata VARCHAR(512),"
                + " created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            st.execute("CREATE TABLE quest_definition_objectives (quest_id VARCHAR(64), objective_id VARCHAR(64),"
                + " type VARCHAR(32), target VARCHAR(128), required_amount INT, description VARCHAR(255),"
                + " sort_order INT, metadata VARCHAR(512))");
            st.execute("CREATE TABLE quest_definition_rewards (quest_id VARCHAR(64), reward_id VARCHAR(64),"
                + " type VARCHAR(32), \"value\" VARCHAR(255), amount INT, description VARCHAR(255),"
                + " metadata VARCHAR(512))");
        }
        executor = Executors.newSingleThreadExecutor();

        DatabaseManager db = mock(DatabaseManager.class, RETURNS_DEEP_STUBS);
        when(db.getType()).thenReturn(DatabaseManager.DatabaseType.MYSQL);
        when(db.table("quest_definitions")).thenReturn("quest_definitions");
        when(db.table("quest_definition_objectives")).thenReturn("quest_definition_objectives");
        when(db.table("quest_definition_rewards")).thenReturn("quest_definition_rewards");
        when(db.getExecutor()).thenReturn(executor);
        when(db.getFallbackTracker().isInFallbackMode()).thenReturn(false);
        when(db.getConnection()).thenAnswer(inv -> counting(DriverManager.getConnection(url)));
        repository = new QuestRepositoryImpl(mock(RVNKQuests.class), db);
    }

    @AfterEach
    void tearDown() throws Exception {
        executor.shutdownNow();
        keepOpen.close();
    }

    /** A connection that counts each prepared statement: one statement is one query here. */
    private Connection counting(Connection real) {
        InvocationHandler h = (proxy, method, args) -> {
            if (method.getName().equals("prepareStatement")) statements.incrementAndGet();
            try {
                return method.invoke(real, args);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw e.getCause();
            }
        };
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class}, h);
    }

    private void quest(String id, int objectives, int rewards) throws Exception {
        try (Statement st = keepOpen.createStatement()) {
            st.execute("INSERT INTO quest_definitions (quest_id, name, description, category, repeatable,"
                + " cooldown_minutes, prerequisites, metadata) VALUES ('" + id + "', 'Quest " + id + "', 'd', 'main',"
                + " FALSE, 0, '[]', '{}')");
            // Inserted in reverse, so the order of the result must come from the query and not from the table.
            for (int i = objectives; i >= 1; i--) {
                st.execute("INSERT INTO quest_definition_objectives VALUES ('" + id + "', '" + id + "_o" + i
                    + "', 'KILL', 'ZOMBIE', " + i + ", 'step', " + i + ", '{}')");
            }
            for (int i = rewards; i >= 1; i--) {
                st.execute("INSERT INTO quest_definition_rewards VALUES ('" + id + "', '" + id + "_r" + i
                    + "', 'ITEM', 'DIAMOND', " + i + ", 'prize', '{}')");
            }
        }
    }

    @Test
    @DisplayName("12 quests: 3 queries, and each quest has only its own rows, in order")
    void aListIsReadWithThreeQueries() throws Exception {
        for (int i = 1; i <= 12; i++) {
            quest(String.format("q%02d", i), i % 4, i % 3);
        }

        List<QuestDTO> quests = repository.findAll().get();

        assertEquals(12, quests.size());
        assertEquals(3, statements.get(), "definitions, journal rows, rewards: not two more for each quest");
        for (int i = 1; i <= 12; i++) {
            QuestDTO q = quests.get(i - 1);
            String id = String.format("q%02d", i);
            assertEquals(id, q.questId());
            assertEquals(i % 4, q.objectives().size(), id + " journal rows");
            assertEquals(i % 3, q.rewards().size(), id + " rewards");
            int n = 1;
            for (ObjectiveDTO o : q.objectives()) {
                assertEquals(id + "_o" + n++, o.objectiveId());
            }
            n = 1;
            for (RewardDTO r : q.rewards()) {
                assertEquals(id + "_r" + n++, r.rewardId());
            }
        }
    }

    @Test
    @DisplayName("a short list still reads each quest by itself and gives the same rows")
    void aShortListGivesTheSameRows() throws Exception {
        quest("a", 2, 1);
        quest("b", 0, 2);

        List<QuestDTO> quests = repository.findAll().get();

        assertEquals(2, quests.size());
        assertEquals(List.of("a_o1", "a_o2"), quests.get(0).objectives().stream().map(ObjectiveDTO::objectiveId).toList());
        assertTrue(quests.get(1).objectives().isEmpty());
        assertEquals(List.of("b_r1", "b_r2"), quests.get(1).rewards().stream().map(RewardDTO::rewardId).toList());
    }
}
