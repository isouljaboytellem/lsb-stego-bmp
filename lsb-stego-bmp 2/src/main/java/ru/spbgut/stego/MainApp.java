package ru.spbgut.stego;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Path;

/**
 * Главное окно приложения — графический интерфейс для стеганографии НЗБ в BMP.
 * <p>
 * Слева отображается исходное (оригинальное) изображение и не заменяется
 * после вложения. Справа — LSB-плоскость стего-изображения.
 * Путь к стего-файлу хранится отдельно и используется для извлечения
 * и формирования плоскости младших бит.
 * </p>
 */
public class MainApp extends Application {

    private static final Logger log = LogManager.getLogger(MainApp.class);

    private final BmpSteganography stego = new BmpSteganography();

    private Path originalPath;
    private Path stegoPath;

    private ImageView originalView;
    private ImageView lsbView;
    private TextArea messageArea;
    private TextArea extractedArea;
    private Label statusLabel;
    private Label capacityLabel;

    @Override
    public void start(Stage primaryStage) {
        primaryStage.setTitle("Стеганография НЗБ — вложение текста в BMP");

        VBox controlPanel = createControlPanel(primaryStage);
        HBox imagesPanel = createImagesPanel();

        statusLabel = new Label("Готово. Выберите исходное BMP-изображение.");
        statusLabel.setWrapText(true);
        statusLabel.setMaxWidth(Double.MAX_VALUE);
        statusLabel.setStyle("-fx-padding: 8; -fx-background-color: #f0f0f0;");

        BorderPane root = new BorderPane();
        root.setLeft(controlPanel);
        root.setCenter(imagesPanel);
        root.setBottom(statusLabel);
        BorderPane.setMargin(controlPanel, new Insets(10));
        BorderPane.setMargin(imagesPanel, new Insets(10));

        Scene scene = new Scene(root, 1100, 700);
        primaryStage.setScene(scene);
        primaryStage.setMinWidth(900);
        primaryStage.setMinHeight(600);
        primaryStage.show();

        log.info("Приложение запущено");
    }

    private VBox createControlPanel(Stage stage) {
        VBox box = new VBox(12);
        box.setPadding(new Insets(10));
        box.setPrefWidth(340);
        box.setStyle("-fx-background-color: #fafafa; -fx-border-color: #ddd;");

        Label title = new Label("Управление");
        title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold;");

        Button btnOpenOriginal = new Button("1. Выбрать оригинал (BMP)");
        btnOpenOriginal.setMaxWidth(Double.MAX_VALUE);
        btnOpenOriginal.setOnAction(e -> openOriginal(stage));

        capacityLabel = new Label("Ёмкость: —");
        capacityLabel.setStyle("-fx-text-fill: #555;");

        Label msgLabel = new Label("Текст для вложения:");
        messageArea = new TextArea();
        messageArea.setPrefRowCount(5);
        messageArea.setWrapText(true);
        messageArea.setPromptText("Введите секретное сообщение (пустая строка допускается)...");

        Button btnEmbed = new Button("2. Встроить и сохранить");
        btnEmbed.setMaxWidth(Double.MAX_VALUE);
        btnEmbed.setStyle("-fx-base: #4CAF50;");
        btnEmbed.setOnAction(e -> embedMessage(stage));

        Button btnOpenStego = new Button("3. Открыть стего-изображение");
        btnOpenStego.setMaxWidth(Double.MAX_VALUE);
        btnOpenStego.setOnAction(e -> openStego(stage));

        Button btnExtract = new Button("4. Извлечь сообщение");
        btnExtract.setMaxWidth(Double.MAX_VALUE);
        btnExtract.setStyle("-fx-base: #2196F3;");
        btnExtract.setOnAction(e -> extractMessage());

        Label extractedLabel = new Label("Извлечённый текст:");
        extractedArea = new TextArea();
        extractedArea.setPrefRowCount(4);
        extractedArea.setWrapText(true);
        extractedArea.setEditable(false);

        Button btnShowLsb = new Button("Показать младшие биты (LSB)");
        btnShowLsb.setMaxWidth(Double.MAX_VALUE);
        btnShowLsb.setOnAction(e -> showLsbPlane());

        Button btnClear = new Button("Очистить");
        btnClear.setMaxWidth(Double.MAX_VALUE);
        btnClear.setOnAction(e -> clearAll());

        box.getChildren().addAll(
                title,
                btnOpenOriginal,
                capacityLabel,
                new Separator(),
                msgLabel,
                messageArea,
                btnEmbed,
                new Separator(),
                btnOpenStego,
                btnExtract,
                extractedLabel,
                extractedArea,
                new Separator(),
                btnShowLsb,
                btnClear
        );
        return box;
    }

    private HBox createImagesPanel() {
        originalView = createImageView("Оригинальное изображение");
        lsbView = createImageView("Младшие биты стегоизображения (LSB)");

        VBox left = new VBox(6, new Label("Оригинальное изображение"), originalView);
        left.setAlignment(Pos.TOP_CENTER);

        VBox right = new VBox(6, new Label("Младшие биты стегоизображения (LSB)"), lsbView);
        right.setAlignment(Pos.TOP_CENTER);

        HBox box = new HBox(15, left, right);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(5));
        return box;
    }

    private ImageView createImageView(String tooltip) {
        ImageView view = new ImageView();
        view.setFitWidth(360);
        view.setFitHeight(360);
        view.setPreserveRatio(true);
        view.setSmooth(true);
        view.setStyle("-fx-border-color: #ccc; -fx-border-width: 1;");
        Tooltip.install(view, new Tooltip(tooltip));
        return view;
    }

    // ==================== Действия ====================

    private void openOriginal(Stage stage) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Выберите исходный BMP-файл");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("BMP Images", "*.bmp", "*.BMP"));
        File file = chooser.showOpenDialog(stage);
        if (file == null) return;

        try {
            originalPath = file.toPath();
            stegoPath = null;          // сбрасываем устаревший стего
            lsbView.setImage(null);

            loadImageToView(originalPath, originalView);

            int capacity = stego.getMaxMessageLength(originalPath);
            capacityLabel.setText("Ёмкость: до " + capacity + " байт UTF-8");
            setStatus("Открыт оригинал: " + file.getName() + ". Ёмкость: " + capacity + " байт UTF-8.");
            log.info("Открыт оригинал: {}", originalPath);
        } catch (StegoException ex) {
            showError("Ошибка открытия файла", ex.getMessage());
            setStatus("Ошибка: " + ex.getMessage());
        }
    }

    private void openStego(Stage stage) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Выберите стего-изображение (BMP)");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("BMP Images", "*.bmp", "*.BMP"));
        File file = chooser.showOpenDialog(stage);
        if (file == null) return;

        try {
            // Не подменяем оригинал: только запоминаем путь для извлечения/LSB
            stegoPath = file.toPath();
            // Быстрая проверка, что файл валидный BMP
            stego.getMaxMessageLength(stegoPath);
            setStatus("Открыто стего-изображение: " + file.getName()
                    + " (оригинал не изменён; используйте «Извлечь» или «Показать LSB»).");
            log.info("Открыт стего-файл: {}", stegoPath);
        } catch (StegoException ex) {
            showError("Ошибка", ex.getMessage());
            setStatus("Ошибка: " + ex.getMessage());
        }
    }

    private void embedMessage(Stage stage) {
        if (originalPath == null) {
            showError("Ошибка", "Сначала выберите исходное BMP-изображение.");
            return;
        }
        // Пустая строка допускается (согласовано с ядром и тестами)
        String text = messageArea.getText();
        if (text == null) {
            text = "";
        }

        FileChooser chooser = new FileChooser();
        chooser.setTitle("Сохранить стего-изображение");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("BMP Images", "*.bmp"));
        chooser.setInitialFileName("stego_" + originalPath.getFileName().toString());
        File outFile = chooser.showSaveDialog(stage);
        if (outFile == null) return; // пользователь отменил

        try {
            stego.embed(originalPath, text, outFile.toPath());
            stegoPath = outFile.toPath();

            // Оригинал НЕ заменяем — он остаётся в originalView
            // Сразу показываем LSB-плоскость сохранённого стего
            byte[] planeBytes = stego.createLsbPlaneImage(stegoPath);
            Image planeImage = new Image(new ByteArrayInputStream(planeBytes));
            lsbView.setImage(planeImage);

            setStatus("Сообщение вложено и сохранено в " + outFile.getName()
                    + ". Справа — LSB-плоскость стегоизображения.");
            log.info("Вложение выполнено: {}", stegoPath);
        } catch (StegoException ex) {
            showError("Ошибка вложения", ex.getMessage());
            setStatus("Ошибка вложения: " + ex.getMessage());
        }
    }

    private void extractMessage() {
        Path path = stegoPath != null ? stegoPath : originalPath;
        if (path == null) {
            showError("Ошибка", "Сначала откройте стего-изображение или оригинал с вложением.");
            return;
        }
        try {
            String extracted = stego.extract(path);
            extractedArea.setText(extracted);
            setStatus("Сообщение извлечено (" + extracted.length() + " символов) из "
                    + path.getFileName() + ".");
            log.info("Извлечение выполнено из {}", path);
        } catch (StegoException ex) {
            showError("Ошибка извлечения", ex.getMessage());
            setStatus("Ошибка извлечения: " + ex.getMessage());
            extractedArea.clear();
        }
    }

    private void showLsbPlane() {
        Path path = stegoPath != null ? stegoPath : originalPath;
        if (path == null) {
            showError("Ошибка", "Нет открытого изображения.");
            return;
        }
        try {
            byte[] planeBytes = stego.createLsbPlaneImage(path);
            Image image = new Image(new ByteArrayInputStream(planeBytes));
            lsbView.setImage(image);
            setStatus("Отображена LSB-плоскость файла: " + path.getFileName());
            log.info("LSB-плоскость отображена для {}", path);
        } catch (StegoException ex) {
            showError("Ошибка формирования LSB-плоскости", ex.getMessage());
            setStatus("Ошибка: " + ex.getMessage());
        }
    }

    private void clearAll() {
        originalPath = null;
        stegoPath = null;
        originalView.setImage(null);
        lsbView.setImage(null);
        messageArea.clear();
        extractedArea.clear();
        capacityLabel.setText("Ёмкость: —");
        setStatus("Очищено. Выберите исходное BMP-изображение.");
    }

    private void loadImageToView(Path path, ImageView view) {
        try {
            Image image = new Image(path.toUri().toString());
            if (image.isError()) {
                byte[] bytes = java.nio.file.Files.readAllBytes(path);
                image = new Image(new ByteArrayInputStream(bytes));
            }
            view.setImage(image);
        } catch (Exception e) {
            log.error("Не удалось загрузить изображение в ImageView", e);
            showError("Ошибка отображения", "Не удалось загрузить изображение: " + e.getMessage());
        }
    }

    private void setStatus(String text) {
        Platform.runLater(() -> statusLabel.setText(text));
    }

    private void showError(String title, String message) {
        Platform.runLater(() -> {
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.setTitle(title);
            alert.setHeaderText(null);
            alert.setContentText(message);
            alert.showAndWait();
        });
        log.warn("{}: {}", title, message);
    }

    public static void main(String[] args) {
        launch(args);
    }
}