package com.fooddelivery.userservice.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import com.fooddelivery.userservice.model.Address;
import com.fooddelivery.userservice.model.User;

@DataJpaTest
@ActiveProfiles("test")
class UserRepositoryIntegrationTest {
	@Autowired private UserRepository userRepository;
	@Autowired private AddressRepository addressRepository;

	@Test
	void emailAndPhoneFindersReflectPersistedUsers() {
		User user = userRepository.saveAndFlush(user("user@example.com", "1234567890"));

		assertEquals(user.getId(), userRepository.findByEmail("user@example.com").orElseThrow().getId());
		assertTrue(userRepository.existsByEmail("user@example.com"));
		assertTrue(userRepository.existsByPhone("1234567890"));
		assertFalse(userRepository.existsByEmail("missing@example.com"));
	}

	@Test
	void emailUniqueConstraintRejectsDuplicateRows() {
		userRepository.saveAndFlush(user("duplicate@example.com", "1111111111"));

		assertThrows(DataIntegrityViolationException.class,
				() -> userRepository.saveAndFlush(user("duplicate@example.com", "2222222222")));
	}

	@Test
	void addressFindersScopeRowsToTheirPersistedOwner() {
		User owner = userRepository.saveAndFlush(user("owner@example.com", "3333333333"));
		User other = userRepository.saveAndFlush(user("other@example.com", "4444444444"));
		Address address = addressRepository.saveAndFlush(address(owner));

		assertEquals(1, addressRepository.findByUser(owner).size());
		assertEquals(address.getId(), addressRepository.findByIdAndUser_Id(address.getId(), owner.getId())
				.orElseThrow().getId());
		assertTrue(addressRepository.findByIdAndUser_Id(address.getId(), other.getId()).isEmpty());
	}

	private User user(String email, String phone) {
		return User.builder()
				.name("Test User")
				.email(email)
				.password("encoded")
				.phone(phone)
				.role(User.Role.CUSTOMER)
				.enabled(true)
				.build();
	}

	private Address address(User user) {
		Address address = new Address();
		address.setUser(user);
		address.setStreet("1 Test Road");
		address.setCity("Test City");
		address.setPincode("12345");
		return address;
	}
}
