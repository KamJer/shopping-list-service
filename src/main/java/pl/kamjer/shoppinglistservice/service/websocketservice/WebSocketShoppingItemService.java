package pl.kamjer.shoppinglistservice.service.websocketservice;

import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;
import pl.kamjer.shoppinglistservice.client.SecClient;
import pl.kamjer.shoppinglistservice.mapping.ShoppingEntityMapper;
import pl.kamjer.shoppinglistservice.mapping.ShoppingItemResolver;
import pl.kamjer.shoppinglistservice.config.websocket.WebSocketDataHolder;
import pl.kamjer.shoppinglistservice.exception.NoResourcesFoundException;
import pl.kamjer.shoppinglistservice.model.AmountType;
import pl.kamjer.shoppinglistservice.model.Category;
import pl.kamjer.shoppinglistservice.model.ModifyState;
import pl.kamjer.shoppinglistservice.model.ShoppingItem;
import pl.kamjer.shoppinglistservice.model.User;
import pl.kamjer.shoppinglistservice.model.dto.ShoppingItemDto;
import pl.kamjer.shoppinglistservice.repository.AmountTypeRepository;
import pl.kamjer.shoppinglistservice.repository.CategoryRepository;
import pl.kamjer.shoppinglistservice.repository.ShoppingItemRepository;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Locale;
import java.util.Optional;

@Service
@Validated
public class WebSocketShoppingItemService extends WebsocketCustomService {

    private final ShoppingItemRepository shoppingItemRepository;
    private final AmountTypeRepository amountTypeRepository;
    private final CategoryRepository categoryRepository;
    private final ShoppingEntityMapper shoppingEntityMapper;
    private final ShoppingItemResolver shoppingItemResolver;

    public WebSocketShoppingItemService(SecClient secClient,
                                        WebSocketDataHolder webSocketDataHolder,
                                        ShoppingItemRepository shoppingItemRepository,
                                        AmountTypeRepository amountTypeRepository,
                                        CategoryRepository categoryRepository,
                                        ShoppingEntityMapper shoppingEntityMapper,
                                        ShoppingItemResolver shoppingItemResolver) {
        super(webSocketDataHolder, secClient);
        this.shoppingItemRepository = shoppingItemRepository;
        this.amountTypeRepository = amountTypeRepository;
        this.categoryRepository = categoryRepository;
        this.shoppingEntityMapper = shoppingEntityMapper;
        this.shoppingItemResolver = shoppingItemResolver;
    }

    @Transactional
    public ShoppingItemDto putShoppingItem(@Valid ShoppingItemDto shoppingItemDto) {
        User user = requireAuthenticatedUser();
        LocalDateTime savedTime = LocalDateTime.now();
        if (shoppingItemDto.getShoppingItemId() > 0) {
            throw new IllegalArgumentException("PUT does not support updates. Use POST instead.");
        }
        Optional<ShoppingItem> mergeCandidate = findMergeCandidate(user, shoppingItemDto);
        if (mergeCandidate.isPresent()) {
            return mergeIntoExisting(shoppingItemDto, mergeCandidate.get(), savedTime);
        }
        ShoppingItem shoppingItem =
                shoppingItemResolver.resolve(user, new HashMap<>(), new HashMap<>(), shoppingItemDto, savedTime);
        shoppingItem.setUserName(user.getUserName());
        shoppingItemRepository.save(shoppingItem);
        shoppingItem.setLocalShoppingItemId(shoppingItemDto.getLocalId());
        shoppingItem.setLocalAmountTypeId(shoppingItemDto.getLocalAmountTypeId());
        shoppingItem.setLocalCategoryId(shoppingItemDto.getLocalCategoryId());
        shoppingItem.setSavedTime(savedTime);
        return shoppingEntityMapper.toShoppingItemDto(shoppingItem, ModifyState.UPDATE, savedTime);
    }

    /**
     * Looks for an existing, non-deleted item of the same user that matches the new item by
     * normalized name (trim + lower case) and amount type — the same deduplication rule the
     * web client applies when adding items coming from recipes.
     */
    private Optional<ShoppingItem> findMergeCandidate(User user, ShoppingItemDto shoppingItemDto) {
        String normalizedName = normalizeItemName(shoppingItemDto.getItemName());
        return shoppingItemRepository.findAllByUserNameAndDeletedFalse(user.getUserName())
                .stream()
                .filter(item -> normalizeItemName(item.getItemName()).equals(normalizedName))
                .filter(item -> item.getItemAmountType() != null
                        && item.getItemAmountType().getAmountTypeId() == shoppingItemDto.getItemAmountTypeId())
                .findFirst();
    }

    private ShoppingItemDto mergeIntoExisting(ShoppingItemDto shoppingItemDto, ShoppingItem item,
                                              LocalDateTime savedTime) {
        double currentAmount = item.getAmount() == null ? 0.0 : item.getAmount();
        double addedAmount = shoppingItemDto.getAmount() == null ? 0.0 : shoppingItemDto.getAmount();
        item.setAmount(currentAmount + addedAmount);
        item.setLocalShoppingItemId(shoppingItemDto.getLocalId());
        item.setLocalAmountTypeId(shoppingItemDto.getLocalAmountTypeId());
        item.setLocalCategoryId(shoppingItemDto.getLocalCategoryId());
        item.setSavedTime(savedTime);
        return shoppingEntityMapper.toShoppingItemDto(item, ModifyState.UPDATE, savedTime);
    }

    private static String normalizeItemName(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    @Transactional
    public ShoppingItemDto postShoppingItem(@Valid ShoppingItemDto shoppingItemDto) {
        User user = requireAuthenticatedUser();
        LocalDateTime savedTime = LocalDateTime.now();
        Optional<ShoppingItem> shoppingItemOptional = shoppingItemRepository.findShoppingItemByUserNameAndShoppingItemId(user.getUserName(), shoppingItemDto.getShoppingItemId());
        if (shoppingItemOptional.isPresent()) {
            Optional<AmountType> amountTypeOptional = amountTypeRepository.findAmountTypeByUserNameAndAmountTypeId(user.getUserName(), shoppingItemDto.getItemAmountTypeId());
            Optional<Category> categoryOptional = categoryRepository.findCategoryByUserNameAndCategoryId(user.getUserName(), shoppingItemDto.getItemCategoryId());
            if (amountTypeOptional.isPresent() && categoryOptional.isPresent()) {
                ShoppingItem shoppingItem = shoppingItemOptional.get();
                shoppingItem.setItemName(shoppingItemDto.getItemName());
                shoppingItem.setItemCategory(categoryOptional.get());
                shoppingItem.setItemAmountType(amountTypeOptional.get());
                shoppingItem.setAmount(shoppingItemDto.getAmount());
                shoppingItem.setDeleted(shoppingItemDto.isDeleted());
                shoppingItem.setBought(shoppingItemDto.isBought());
                shoppingItem.setLocalShoppingItemId(shoppingItemDto.getLocalId());
                shoppingItem.setLocalAmountTypeId(shoppingItemDto.getLocalAmountTypeId());
                shoppingItem.setLocalCategoryId(shoppingItemDto.getLocalCategoryId());
                shoppingItem.setSavedTime(savedTime);
                return shoppingEntityMapper.toShoppingItemDto(shoppingItem, ModifyState.UPDATE, savedTime);
            } else {
                throw new NoResourcesFoundException("Such Amount Type or Category does not exist");
            }
        } else {
            throw new IllegalArgumentException("UPDATE dla nieistniejacego ShoppingItem o id=" + shoppingItemDto.getShoppingItemId());
        }
    }

    @Transactional
    public ShoppingItemDto deleteShoppingItem(@Valid ShoppingItemDto shoppingItemDto) {
        User user = requireAuthenticatedUser();
        LocalDateTime savedTime = LocalDateTime.now();
        Optional<ShoppingItem> shoppingItemOptional = shoppingItemRepository.findShoppingItemByUserNameAndShoppingItemId(user.getUserName(), shoppingItemDto.getShoppingItemId());
        if (shoppingItemOptional.isPresent()) {
            ShoppingItem shoppingItemToDelete = shoppingItemOptional.get();
            shoppingItemToDelete.setDeleted(shoppingItemDto.isDeleted());
            shoppingItemToDelete.setLocalShoppingItemId(shoppingItemDto.getLocalId());
            shoppingItemToDelete.setLocalAmountTypeId(shoppingItemDto.getLocalAmountTypeId());
            shoppingItemToDelete.setLocalCategoryId(shoppingItemDto.getLocalCategoryId());
            shoppingItemToDelete.setSavedTime(savedTime);
            return shoppingEntityMapper.toShoppingItemDto(shoppingItemToDelete, ModifyState.DELETE);
        }
//        if data does not exist in a database send it to client to delete anyway since it does not exist no action necessary
        return shoppingEntityMapper.copyShoppingItemDto(shoppingItemDto, ModifyState.DELETE, savedTime);

    }
}
