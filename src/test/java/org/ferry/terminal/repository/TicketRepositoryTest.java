package org.ferry.terminal.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.ferry.terminal.model.CorporateTicket;
import org.ferry.terminal.model.FerryTicket;
import org.ferry.terminal.model.Option;
import org.ferry.terminal.model.PromoCode;
import org.ferry.terminal.model.UserTicket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Интеграционные тесты слоя доступа к данным.
 * База — H2 В ПАМЯТИ (jdbc:h2:mem:...): тесты быстрые
 * и не засоряют рабочую файловую базу ./data.
 * Каждый тест работает со свежей базой (уникальное имя).
 */
class TicketRepositoryTest {

    private TicketRepository repository;

    @BeforeEach
    void setUp() {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        repository = new TicketRepository(url, "sa", "");
        repository.initDatabase();
    }

    @Test
    void saveAndLoadRestoresTicketCompletely() {
        // Arrange — билет с двумя опциями и промокодом
        FerryTicket original = new UserTicket("Александр", 3000.0, "С легковым авто");
        original.setPhone("+79991234567");
        original.addOption(new Option("Место для автомобиля", 2000.0));
        original.addOption(new Option("Питание на борту", 800.0));
        original.setAppliedPromo(new PromoCode("SALE10", 10.0, LocalDate.now().plusDays(5)));

        // Act
        repository.save("alex@mail.ru", original);
        FerryTicket loaded = repository.findByEmail("alex@mail.ru");

        // Assert — цена после персистентности совпала с исходной
        assertNotNull(loaded);
        assertEquals("Александр", loaded.getPassengerName());
        assertEquals("+79991234567", loaded.getPhone());
        assertEquals(2, loaded.getAppliedOptions().size());
        assertEquals(original.calculateFinalPrice(), loaded.calculateFinalPrice(), 0.01);
    }

    @Test
    void findByEmailReturnsNullForUnknownEmail() {
        // Arrange — база пуста

        // Act + Assert
        assertNull(repository.findByEmail("ghost@mail.ru"));
    }

    @Test
    void findAllReturnsEverySavedTicket() {
        // Arrange
        repository.save("a@mail.ru", new UserTicket("Первый", 1000.0, "Пешеход"));
        repository.save("b@mail.ru",
                new CorporateTicket("ООО «Ромашка»", 2000.0, "Пешеход", 5));

        // Act
        List<FerryTicket> all = repository.findAll();

        // Assert — оба типа наследников восстановлены корректно
        assertEquals(2, all.size());
        assertTrue(all.stream().anyMatch(t -> t instanceof CorporateTicket));
        assertTrue(all.stream().anyMatch(t -> t instanceof UserTicket));
    }

    @Test
    void corporateTicketKeepsLicensesAfterReload() {
        // Arrange — (2000 * 1.0 + 500) * 5 = 12500
        CorporateTicket corp = new CorporateTicket("ООО «Волга-Тур»", 2000.0, "Пешеход", 5);
        corp.addOption(new Option("Wi-Fi", 500.0));
        repository.save("corp@mail.ru", corp);

        // Act
        FerryTicket loaded = repository.findByEmail("corp@mail.ru");

        // Assert
        assertEquals(5, ((CorporateTicket) loaded).getActiveLicensesCount());
        assertEquals(12500.0, loaded.calculateFinalPrice(), 0.01);
    }

    @Test
    void saveTwiceUpdatesInsteadOfDuplicating() {
        // Arrange
        FerryTicket ticket = new UserTicket("Иван", 1000.0, "Пешеход");
        repository.save("ivan@mail.ru", ticket);

        // Act — повторное сохранение того же email (MERGE)
        ticket.addOption(new Option("Wi-Fi", 300.0));
        repository.save("ivan@mail.ru", ticket);

        // Assert — дубликата нет, опции обновились
        assertEquals(1, repository.findAll().size());
        assertEquals(1, repository.findByEmail("ivan@mail.ru").getAppliedOptions().size());
    }
}
