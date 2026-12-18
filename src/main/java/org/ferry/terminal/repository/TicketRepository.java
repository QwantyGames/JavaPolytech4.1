package org.ferry.terminal.repository;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.ferry.terminal.exception.DataAccessException;
import org.ferry.terminal.model.CorporateTicket;
import org.ferry.terminal.model.FerryTicket;
import org.ferry.terminal.model.Option;
import org.ferry.terminal.model.PromoCode;
import org.ferry.terminal.model.UserTicket;

/**
 * Слой доступа к данным (Data Access Layer / Repository).
 * Весь SQL и JDBC изолирован строго внутри этого пакета:
 * классы model и billing не импортируют java.sql.*.
 *
 * Правила безопасности:
 * — только PreparedStatement (защита от SQL-инъекций);
 * — Connection/PreparedStatement/ResultSet закрываются через
 *   try-with-resources (защита от утечки соединений);
 * — запись билета вместе с опциями выполняется в одной транзакции.
 */
public class TicketRepository {

    private static final String INSERT_TICKET = """
            MERGE INTO tickets (email, phone, owner_name, ticket_kind, ticket_type,
                                base_price, licenses_count, balance,
                                promo_code, promo_discount, promo_expiration)
            KEY(email) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String DELETE_OPTIONS =
            "DELETE FROM ticket_options WHERE ticket_email = ?";

    private static final String INSERT_OPTION =
            "INSERT INTO ticket_options (ticket_email, option_name, option_price) VALUES (?, ?, ?)";

    private static final String SELECT_BY_EMAIL =
            "SELECT * FROM tickets WHERE email = ?";

    private static final String SELECT_ALL =
            "SELECT * FROM tickets ORDER BY owner_name";

    private static final String SELECT_OPTIONS =
            "SELECT option_name, option_price FROM ticket_options WHERE ticket_email = ?";

    private final String jdbcUrl;
    private final String user;
    private final String password;

    public TicketRepository(String jdbcUrl, String user, String password) {
        this.jdbcUrl = jdbcUrl;
        this.user = user;
        this.password = password;
    }

    private Connection getConnection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, user, password);
    }

    /**
     * Читает schema.sql из ресурсов и выполняет DDL-скрипт при старте.
     */
    public void initDatabase() {
        String sql;
        try (InputStream in = getClass().getResourceAsStream("/schema.sql")) {
            if (in == null) {
                throw new DataAccessException("Файл schema.sql не найден в ресурсах", null);
            }
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DataAccessException("Не удалось прочитать schema.sql", e);
        }

        // DDL-скрипт из доверенного ресурса приложения — здесь Statement допустим
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
        } catch (SQLException e) {
            throw new DataAccessException("Ошибка инициализации схемы БД", e);
        }
    }

    /**
     * Сохраняет билет и все его опции в ОДНОЙ транзакции:
     * либо записывается и билет, и все опции, либо не записывается ничего.
     */
    public void save(String email, FerryTicket ticket) {
        try (Connection conn = getConnection()) {
            conn.setAutoCommit(false); // начало транзакции
            try (PreparedStatement ps = conn.prepareStatement(INSERT_TICKET)) {
                ps.setString(1, email);
                ps.setString(2, ticket.getPhone());
                ps.setString(3, ticket.getPassengerName());
                ps.setString(4, ticket instanceof CorporateTicket ? "CORPORATE" : "USER");
                ps.setString(5, ticket.getTicketType());
                ps.setDouble(6, ticket.getBasePrice());
                ps.setInt(7, ticket instanceof CorporateTicket corp
                        ? corp.getActiveLicensesCount() : 1);
                ps.setDouble(8, ticket.getBalance());

                PromoCode promo = ticket.getAppliedPromo();
                if (promo != null) {
                    ps.setString(9, promo.getCode());
                    ps.setDouble(10, promo.getDiscountPercent());
                    ps.setDate(11, Date.valueOf(promo.getExpirationDate()));
                } else {
                    ps.setNull(9, java.sql.Types.VARCHAR);
                    ps.setNull(10, java.sql.Types.DOUBLE);
                    ps.setNull(11, java.sql.Types.DATE);
                }
                ps.executeUpdate();
            }

            // Опции перезаписываем целиком: удалили старые -> вставили актуальные
            try (PreparedStatement ps = conn.prepareStatement(DELETE_OPTIONS)) {
                ps.setString(1, email);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(INSERT_OPTION)) {
                for (Option option : ticket.getAppliedOptions()) {
                    ps.setString(1, email);
                    ps.setString(2, option.getName());
                    ps.setDouble(3, option.getPrice());
                    ps.addBatch();
                }
                ps.executeBatch();
            }

            conn.commit(); // фиксируем транзакцию
        } catch (SQLException e) {
            throw new DataAccessException("Ошибка сохранения билета " + email, e);
        }
    }

    /**
     * Ищет билет по email. Возвращает null, если запись не найдена.
     */
    public FerryTicket findByEmail(String email) {
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_BY_EMAIL)) {
            ps.setString(1, email);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return mapRowToTicket(rs, email);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Ошибка поиска билета " + email, e);
        }
    }

    /**
     * Возвращает все билеты из базы (для аналитики Stream API).
     */
    public List<FerryTicket> findAll() {
        List<FerryTicket> result = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_ALL);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                result.add(mapRowToTicket(rs, rs.getString("email")));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Ошибка чтения списка билетов", e);
        }
        return result;
    }

    // ============ Восстановление объектов из ResultSet ============

    private FerryTicket mapRowToTicket(ResultSet rs, String email) throws SQLException {
        String ownerName = rs.getString("owner_name");
        String kind = rs.getString("ticket_kind");
        String ticketType = rs.getString("ticket_type");
        double basePrice = rs.getDouble("base_price");

        FerryTicket ticket;
        if ("CORPORATE".equals(kind)) {
            ticket = new CorporateTicket(ownerName, basePrice, ticketType,
                    rs.getInt("licenses_count"));
        } else {
            ticket = new UserTicket(ownerName, basePrice, ticketType);
        }

        ticket.setEmail(email);
        ticket.setPhone(rs.getString("phone"));
        double balance = rs.getDouble("balance");
        if (balance > 0) {
            ticket.deposit(balance);
        }

        String promoCode = rs.getString("promo_code");
        if (promoCode != null) {
            Date expiration = rs.getDate("promo_expiration");
            LocalDate expires = expiration != null
                    ? expiration.toLocalDate() : LocalDate.now().plusYears(1);
            ticket.setAppliedPromo(
                    new PromoCode(promoCode, rs.getDouble("promo_discount"), expires));
        }

        for (Option option : loadOptions(email)) {
            ticket.addOption(option);
        }
        return ticket;
    }

    private List<Option> loadOptions(String email) {
        List<Option> options = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_OPTIONS)) {
            ps.setString(1, email);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    options.add(new Option(rs.getString("option_name"),
                            rs.getDouble("option_price")));
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Ошибка чтения опций билета " + email, e);
        }
        return options;
    }
}
