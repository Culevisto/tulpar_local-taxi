import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:tulpar_mobile/app.dart';
import 'package:tulpar_mobile/app_services.dart';
import 'package:tulpar_mobile/core/models/enums.dart';
import 'package:tulpar_mobile/core/widgets/kit.dart';

import 'mock_server_test.dart' show single;
import 'support/harness.dart';

/// Настоящие шрифты приложения: иначе ширина текста в тестах не похожа на реальную.
Future<void> loadFonts() async {
  for (final (family, files) in const [
    ('Inter', ['Inter-400', 'Inter-600', 'Inter-700']),
    ('JetBrainsMono', ['JetBrainsMono-500', 'JetBrainsMono-700']),
  ]) {
    final l = FontLoader(family);
    for (final f in files) {
      l.addFont(rootBundle.load('assets/fonts/$f.ttf'));
    }
    await l.load();
  }
}

extension on WidgetTester {
  /// Анимации загрузки бесконечны, поэтому вместо pumpAndSettle продвигаем время шагами.
  Future<void> wait(int seconds) async {
    for (var i = 0; i < seconds * 2; i++) {
      await pump(const Duration(milliseconds: 500));
    }
  }

  Future<void> hit(String text) async {
    final f = find.text(text).last;
    await ensureVisible(f);
    await pump(const Duration(milliseconds: 100));
    await tap(f);
    await wait(1);
  }

  Future<AppServices> open({Size size = const Size(390, 844), String lang = 'en', double scale = 1}) async {
    view.physicalSize = size;
    view.devicePixelRatio = 1;
    platformDispatcher.textScaleFactorTestValue = scale;
    addTearDown(view.reset);
    addTearDown(platformDispatcher.clearAllTestValues);
    final app = (await runAsync(() => makeApp(prefs: {'lang': lang})))!;
    await pumpWidget(TulparApp(app: app));
    await wait(1);
    return app;
  }

  Future<void> signIn(AppServices app, String phone) async {
    await hit(app.language.value == 'ky' ? 'Улантуу' : 'Continue');
    await enterText(find.byType(TextField), phone);
    await hit(app.language.value == 'ky' ? 'OTP кодду жөнөтүү' : 'Send OTP Code');
    await enterText(find.byType(TextField), '123456');
    await pump();
    await hit(app.language.value == 'ky' ? 'Ырастоо жана Кирүү' : 'Verify & Continue');
    await wait(1);
  }

  Future<void> close() async {
    await pumpWidget(const SizedBox());
    await pump(const Duration(seconds: 6));
  }

  Future<void> chooseAddress(String row, String query, String result) async {
    await hit(row);
    await wait(1);
    await enterText(find.byType(TextField).last, query);
    await wait(1);
    await hit(result);
    await wait(1);
  }
}

void main() {
  setUpAll(() async {
    TestWidgetsFlutterBinding.ensureInitialized();
    await loadFonts();
  });

  testWidgets('пассажир: вход, заказ, поездка до конца, оценка', (t) async {
    final app = await t.open();
    await t.signIn(app, '0700 12-34-56');
    await t.chooseAddress('Where from?', 'osh', 'Osh Bazaar, East');
    await t.chooseAddress('Where to?', 'asanbay', 'Asanbay Residence, Gate 2');
    expect(find.text('ECONOMY'), findsOneWidget);
    await t.hit('BUSINESS');
    await t.hit('Mock QR');
    final confirm = find.textContaining('Confirm Ride');
    await t.ensureVisible(confirm);
    await t.pump();
    await t.tap(confirm);
    await t.wait(1);
    expect(find.text('Looking for a driver near you'), findsOneWidget);
    await t.wait(8);
    expect(find.text('Azamat', findRichText: true), findsNothing);
    expect(find.textContaining('Azamat', findRichText: true), findsOneWidget);
    expect(find.byTooltip('Call +996 555 987 654'), findsOneWidget);
    expect(find.textContaining('You can pay by QR once'), findsOneWidget);
    await t.wait(4);
    expect(find.textContaining('Driver arrives in'), findsOneWidget);
    await t.wait(70);
    await t.scrollUntilVisible(find.text('Cannot cancel after 50% progress'), 100, scrollable: find.byType(Scrollable).last);
    await t.wait(40);
    expect(find.text('You have arrived'), findsOneWidget);
    expect(find.byTooltip('Call +996 555 987 654'), findsNothing);
    await t.hit('Pay by QR');
    await t.hit('Simulate successful payment');
    expect(find.textContaining('· Paid'), findsOneWidget);
    await t.hit('Rate / Report');
    await t.hit('Submit');
    expect(find.text('Thank you for your rating'), findsOneWidget);
    await t.wait(3);
    // Оценить второй раз нельзя, пожаловаться можно.
    expect(find.text('Rate / Report'), findsNothing);
    await t.hit('Report');
    await t.hit('Vehicle');
    await t.enterText(find.byType(TextField), 'Broken seat belt');
    await t.pump();
    await t.hit('Submit');
    expect(find.text('Complaint submitted'), findsOneWidget);
    await t.wait(5);
    await t.hit('Book a new ride');
    expect(find.text('Where to?'), findsOneWidget);
    await t.close();
  });

  testWidgets('водитель: оффер, все шаги, наличные, заработок', (t) async {
    final app = await t.open();
    app.mock!.settings.nextOffer = 'CASH';
    await t.signIn(app, '0555 98-76-54');
    expect(find.text('ONLINE · GPS Live'), findsOneWidget);
    await t.wait(8);
    expect(find.text('NEW DISPATCH OFFER'), findsOneWidget);
    await t.hit('ACCEPT');
    expect(find.text('#4521'), findsWidgets);
    await t.hit('Drive to pickup');
    await t.hit("I've Arrived");
    await t.hit('Start Trip');
    await t.wait(35);
    await t.scrollUntilVisible(find.text('Cannot cancel after 50% progress'), 100, scrollable: find.byType(Scrollable).last);
    await t.hit('Complete Trip');
    // До высадки далеко: приложение переспрашивает, чтобы случайное нажатие не закрыло заказ.
    await t.hit('Keep driving');
    expect(find.text('In progress'), findsWidgets);
    await t.hit('Complete Trip');
    await t.hit('Complete here');
    await t.wait(1);
    expect(find.text('Collect Cash'), findsWidgets);
    await t.tap(find.textContaining('Confirm received:'));
    await t.wait(1);
    expect(find.textContaining('Commission charged:'), findsOneWidget);
    expect(find.text('Trip completed'), findsOneWidget);
    // Следующий оффер может прийти в любую секунду и закрыть экран: водитель его отклоняет.
    await t.wait(10);
    expect(find.text('NEW DISPATCH OFFER'), findsOneWidget);
    await t.hit('DECLINE');
    await t.hit('Back to the line');
    await t.hit('Earnings');
    await t.wait(1);
    expect(find.text('Cash commission'), findsWidgets);
    expect(app.mock!.telemetryCount, greaterThan(5));
    await t.close();
  });

  testWidgets('новый водитель: анкета, отказ, повторная отправка, одобрение', (t) async {
    final app = await t.open();
    await t.hit('Continue');
    await t.enterText(find.byType(TextField), '0555112233');
    await t.hit('Send OTP Code');
    await t.enterText(find.byType(TextField), '123456');
    await t.pump();
    await t.hit('Verify & Continue');
    await t.hit('DRIVER');
    await t.enterText(find.widgetWithText(TextField, 'First name'), 'Bek');
    await t.enterText(find.widgetWithText(TextField, 'Last name'), 'Aliev');
    await t.hit('Create account');
    await t.wait(1);
    expect(find.text('Fill in the application'), findsOneWidget);
    await t.hit('Submit for Verification');
    expect(find.text('Fill in this field'), findsWidgets);
    for (final (f, v) in const [
      ('Make', 'Honda'),
      ('Model', 'Fit'),
      ('Year', '2015'),
      ('Color', 'White'),
      ('License plate', '01KG 1'),
      ('Driver license #', 'KG-1'),
    ]) {
      await t.enterText(find.widgetWithText(TextField, f), v);
    }
    await t.hit('Submit for Verification');
    await t.wait(1);
    expect(find.text('Verification PENDING'), findsOneWidget);
    final id = app.session.user!.id;
    app.mock!.setVerification(id, DriverVerification.REJECTED);
    await t.wait(16);
    expect(find.text('Verification REJECTED'), findsOneWidget);
    app.mock!.setVerification(id, DriverVerification.VERIFIED);
    await t.wait(16);
    await t.hit('GO ONLINE');
    expect(find.text('ONLINE · GPS Live'), findsOneWidget);
    await t.close();
  });

  testWidgets('маленький экран, кыргызский, крупный шрифт: ничего не вылезает', (t) async {
    final app = await t.open(size: const Size(320, 640), lang: 'ky', scale: 1.3);
    await t.signIn(app, '0700 65-43-21');
    await t.hit('Сапарлар');
    await t.hit('Профиль');
    await t.hit('Карта');
    app.mock!.settings.nextError = null;
    await t.close();
    final driver = await t.open(size: const Size(320, 640), lang: 'ky', scale: 1.3);
    driver.mock!.settings.nextOffer = 'B2B';
    await t.signIn(driver, '0555 87-65-43');
    await t.hit('Киреше');
    await t.hit('Тарых');
    await t.hit('Профиль');
    await t.hit('Иштөө');
    await t.wait(5);
    expect(find.text('ЖАҢЫ БУЙРУТМА СУНУШУ'), findsOneWidget);
    await t.hit('КАБЫЛ АЛУУ');
    await t.hit('Жолго чыгуу');
    await t.hit('Мен келдим');
    await t.hit('Сапарды баштоо');
    expect(find.text('Аялдама бүттү'), findsNWidgets(2));
    await t.close();
  });

  testWidgets('зритель по ссылке видит, что водителя не нашли', (t) async {
    final app = await t.open();
    app.mock!.settings.nextTrip = 'NO_DRIVER';
    late String url;
    await t.runAsync(() async {
      await login(app, '+996700123456');
      final q = await app.pricing.quote(single());
      final trip = await app.trips.create(quoteId: q.quotes.first.quoteId, paymentMethod: PaymentMethod.CASH);
      url = (await app.share.create(trip.id)).shareUrl;
    });
    await t.hit('Open a shared trip link');
    await t.enterText(find.byType(TextField), url);
    await t.hit('Open');
    await t.wait(2);
    expect(find.text('Asanbay → Chuy 148'), findsOneWidget);
    await t.wait(9);
    expect(find.text('No driver was found for this trip.'), findsOneWidget);
    await t.close();
  });

  testWidgets('обрыв связи показывает плашку и сам восстанавливается', (t) async {
    final app = await t.open();
    await t.signIn(app, '0700 12-34-56');
    app.mock!.setOffline(true);
    await t.wait(2);
    expect(find.text('Connection lost. Reconnecting…'), findsOneWidget);
    app.mock!.setOffline(false);
    await t.wait(12);
    expect(find.text('Connection lost. Reconnecting…'), findsNothing);
    expect(find.byType(Loading), findsNothing);
    await t.close();
  });
}
