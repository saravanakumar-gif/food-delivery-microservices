package com.fooddelivery.userservice.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;

import com.fooddelivery.userservice.dto.request.AddressRequest;
import com.fooddelivery.userservice.dto.request.UpdateProfileRequest;
import com.fooddelivery.userservice.model.User;
import com.fooddelivery.userservice.model.Address;
import com.fooddelivery.userservice.repository.AddressRepository;
import com.fooddelivery.userservice.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class UserOwnershipSecurityTest {
	@Mock private UserRepository userRepository;
	@Mock private AddressRepository addressRepository;
	@InjectMocks private UserService userService;

	private User currentUser;

	@BeforeEach
	void setUp() {
		currentUser = User.builder()
				.id(UUID.randomUUID())
				.name("Current User")
				.email("current@example.com")
				.password("encoded")
				.phone("1234567890")
				.role(User.Role.CUSTOMER)
				.enabled(true)
				.build();
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				currentUser.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
		when(userRepository.findByEmail(currentUser.getEmail())).thenReturn(Optional.of(currentUser));
	}

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void cannotReadAnotherUsersProfileById() {
		assertThrows(AccessDeniedException.class, () -> userService.getUserById(UUID.randomUUID()));
		verify(userRepository, never()).findById(org.mockito.ArgumentMatchers.any());
	}

	@Test
	void addressLookupScopesTheDatabaseQueryToTheCurrentUser() {
		UUID addressId = UUID.randomUUID();
		when(addressRepository.findByIdAndUser_Id(addressId, currentUser.getId())).thenReturn(Optional.empty());

		assertThrows(ResponseStatusException.class, () -> userService.getAddressById(addressId));
		verify(addressRepository).findByIdAndUser_Id(addressId, currentUser.getId());
		verify(addressRepository, never()).findById(addressId);
	}

	@Test
	void canReadAnAddressOwnedByTheCurrentUser() {
		UUID addressId = UUID.randomUUID();
		Address address = new Address();
		address.setId(addressId);
		address.setUser(currentUser);
		address.setStreet("1 Main Street");
		address.setCity("Test City");
		address.setPincode("12345");
		when(addressRepository.findByIdAndUser_Id(addressId, currentUser.getId()))
				.thenReturn(Optional.of(address));

		org.junit.jupiter.api.Assertions.assertEquals(addressId, userService.getAddressById(addressId).getId());
	}

	@Test
	void addingADefaultAddressDemotesTheExistingDefault() {
		Address existingDefault = new Address();
		existingDefault.setUser(currentUser);
		existingDefault.setDefault(true);
		when(addressRepository.findByUser(currentUser)).thenReturn(List.of(existingDefault));
		AddressRequest request = new AddressRequest("2 Main Street", "Test City", "12345",
				1.0, 2.0, true);

		var response = userService.addAddress(request);

		assertEquals("2 Main Street", response.getStreet());
		assertEquals(true, response.isDefault());
		assertEquals(false, existingDefault.isDefault());
		verify(addressRepository).save(existingDefault);
		verify(addressRepository).save(org.mockito.ArgumentMatchers.argThat(address ->
				address.getUser().equals(currentUser)
						&& "2 Main Street".equals(address.getStreet())
						&& address.isDefault()));
	}

	@Test
	void profileUpdateLeavesUnspecifiedFieldsUnchanged() {
		var response = userService.updateProfile(new UpdateProfileRequest("", null));

		assertEquals("Current User", response.getName());
		assertEquals("1234567890", response.getPhone());
		verify(userRepository).save(currentUser);
	}
}
