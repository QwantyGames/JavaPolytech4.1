package org.ferry.terminal;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import net.datafaker.Faker;
import org.ferry.terminal.billing.FerryTerminal;
import org.ferry.terminal.exception.DuplicateTicketException;
import org.ferry.terminal.exception.InsufficientFundsException;
import org.ferry.terminal.exception.InvalidEmailException;
import org.ferry.terminal.exception.InvalidPromoCodeException;
import org.ferry.terminal.exception.InvalidTicketException;
import org.ferry.terminal.exception.PromoCodeExpiredException;
import org.ferry.terminal.exception.TicketNotFoundException;
import org.ferry.terminal.model.CorporateTicket;
import org.ferry.terminal.model.FerryTicket;
import org.ferry.terminal.model.Option;
import org.ferry.terminal.model.PromoCode;
import org.ferry.terminal.model.UserTicket;
import org.ferry.terminal.repository.TicketRepository;
import org.ferry.terminal.service.impl.EmailNotification;
import org.ferry.terminal.service.impl.SmsNotification;

/**
 * Точка входа: демонстрация ПЕРСИСТЕНТНОСТИ.
 *
 * Первый запуск: база пуста -> генерируются 30 клиентов (Datafaker)
 * и сохраняются в файл ./data/ferry_db.mv.db.
 *
 * Второй запуск: генератор можно закомментировать (или он сам пропустится —
 * база уже не пуста), программа читает данные ИЗ ФАЙЛА и выводит ту же
 * статистику. Это доказывает, что данные пережили завершение программы.
 */
public class Main {

    /** База хранится в локальном файле проекта. */
    private static final String JDBC_URL = "jdbc:h2:./data/ferry_db";
    private static final String DB_USER = "sa";
    private static final String DB_PASSWORD = "";

    private static final int CLIENTS_COUNT = 30;

    private static final String[] TICKET_TYPES =
            {"Пешеход", "С мотоциклом", "С легковым авто"};

    private static final Option[] OPTION_POOL = {
            new Option("Место для автомобиля", 2000.0),
            new Option("Питание на борту", 800.0),
            new Option("Wi-Fi", 300.0),
            new Option("Каюта повышенной комфортности", 1500.0),
            new Option("Приоритетная посадка", 500.0)
    };

    public static void main(String[] args) {

        // Инициализация слоя доступа к данным и схемы БД
        TicketRepository repository = new TicketRepository(JDBC_URL, DB_USER, DB_PASSWORD);
        repository.initDatabase();

        FerryTerminal terminal = new FerryTerminal(new EmailNotification(), repository);

        // === Генерация данных ТОЛЬКО если база пуста (первый запуск) ===
        if (terminal.getAllTickets().isEmpty()) {
            System.out.println("=== Первый запуск: генерация клиентов (Datafaker) ===\n");
            generateClients(terminal, CLIENTS_COUNT);
        } else {
            System.out.println("=== Повторный запуск: данные прочитаны из файла БД ===\n");
        }
        System.out.println("Клиентов в базе: " + terminal.getTotalClientsCount());

        // === Демонстрация отправки уведомлений (email + SMS, первая десятка) ===
        System.out.println("\n=== Оплата с уведомлениями (первые 10 клиентов) ===\n");
        FerryTerminal smsTerminal = new FerryTerminal(new SmsNotification(), repository);
        List<FerryTicket> all = terminal.getAllTickets();
        int notified = 0;
        for (FerryTicket ticket : all) {
            if (notified >= 10) {
                break;
            }
            // Чередуем каналы: четные — Email на почту, нечетные — SMS на телефон
            boolean bySms = notified % 2 != 0;
            FerryTerminal current = bySms ? smsTerminal : terminal;
            String contact = bySms ? ticket.getPhone() : ticket.getEmail();
            try {
                current.processPayment(ticket.getEmail(), contact);
                notified++;
            } catch (TicketNotFoundException | InsufficientFundsException e) {
                System.out.println("[ОШИБКА оплаты] " + e.getMessage());
            }
        }

        // === Аналитика Stream API (данные — из файла БД) ===
        System.out.println("\n=== Аналитика базы (Stream API) ===\n");

        double vipThreshold = 10000.0;
        List<FerryTicket> vipClients = terminal.findVipClients(vipThreshold);
        System.out.printf("VIP-клиенты с чеком дороже %.2f руб. (%d шт.):%n",
                vipThreshold, vipClients.size());
        vipClients.stream()
                .map(t -> String.format("  - %s (%s): %.2f руб.",
                        t.getPassengerName(), t.getTicketType(), t.calculateFinalPrice()))
                .forEach(System.out::println);

        System.out.printf("%nПотенциальная выручка по всей базе: %.2f руб.%n",
                terminal.calculateTotalRevenue());

        System.out.println("\nКоличество билетов по типам:");
        Map<String, List<FerryTicket>> grouped = terminal.groupByTicketType();
        grouped.forEach((type, tickets) ->
                System.out.println("  " + type + " -> " + tickets.size() + " клиент(ов)"));

        System.out.printf("%nСредний чек по базе: %.2f руб.%n",
                terminal.calculateAverageCheck());

        // === Исключения из ЛР3 продолжают работать: битые данные в БД не попадают ===
        System.out.println("\n=== Контроль исключений (ЛР3) ===\n");
        try {
            terminal.registerTicket("fake-email", new UserTicket("Иван", 2000.0));
        } catch (DuplicateTicketException | InvalidEmailException e) {
            System.out.println("[ОШИБКА регистрации] " + e.getMessage());
        }
        try {
            FerryTicket broken = new UserTicket("Мария", -500.0);
        } catch (InvalidTicketException e) {
            System.out.println("[ОШИБКА создания билета] " + e.getMessage());
        }
        try {
            new PromoCode("ПРОМО С ПРОБЕЛАМИ", 10.0, LocalDate.now().plusDays(1));
        } catch (InvalidPromoCodeException e) {
            System.out.println("[ОШИБКА промокода] " + e.getMessage());
        }
        try {
            PromoCode expired = new PromoCode("FERRY10", 10.0, LocalDate.now().minusDays(1));
            expired.ensureNotExpired();
        } catch (PromoCodeExpiredException e) {
            System.out.println("[ОШИБКА промокода] " + e.getMessage());
        }

        FerryTerminal.printGlobalStats();
        System.out.println("\nПрограмма завершилась штатно. "
                + "Перезапустите — данные останутся в файле ./data/ferry_db.mv.db");
    }

    /**
     * Метод-генератор: наполняет базу реалистичными клиентами через Datafaker.
     */
    private static void generateClients(FerryTerminal terminal, int count) {
        Faker faker = new Faker(Locale.of("en"));
        Random random = new Random();

        int created = 0;
        while (created < count) {
            FerryTicket ticket;

            if (random.nextInt(100) < 20) {
                ticket = new CorporateTicket(
                        faker.company().name(),
                        1500.0 + random.nextInt(4000),
                        "Пешеход",
                        2 + random.nextInt(20));
            } else {
                ticket = new UserTicket(
                        faker.name().fullName(),
                        1500.0 + random.nextInt(4000),
                        TICKET_TYPES[random.nextInt(TICKET_TYPES.length)]);
            }

            int optionsCount = random.nextInt(4);
            for (int i = 0; i < optionsCount; i++) {
                ticket.addOption(OPTION_POOL[random.nextInt(OPTION_POOL.length)]);
            }

            ticket.setPhone("+79" + (100000000 + random.nextInt(900000000)));
            ticket.deposit(100000.0);

            // Части физ. лиц выдаем действующий промокод
            if (ticket instanceof UserTicket && random.nextInt(100) < 30) {
                ticket.setAppliedPromo(new PromoCode("FERRY" + random.nextInt(100),
                        5.0 + random.nextInt(20), LocalDate.now().plusMonths(1)));
            }

            String email = faker.internet().emailAddress();
            try {
                terminal.registerTicket(email, ticket);
                created++;
            } catch (DuplicateTicketException | InvalidEmailException e) {
                System.out.println("[Генератор] Пропуск записи: " + e.getMessage());
            }
        }
        System.out.println("Сгенерировано и сохранено в БД клиентов: " + created);
    }
}
