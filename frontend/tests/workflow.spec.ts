import { expect, test, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';

async function login(page: Page, name: string, password: string) {
  await page.goto('/login');
  await page.getByLabel('Логин').fill(name);
  await page.locator('input[name=password]').fill(password);
  await page.getByRole('button', { name: 'Войти', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Обзор логистики' })).toBeVisible();
}

test('analyst imports a control CSV, optimizes, and manager approves and exports', async ({ browser, page }) => {
  const consoleErrors: string[] = [];
  page.on('pageerror', error => consoleErrors.push(error.message));
  await login(page, 'analyst', 'AnalystDemo!2026');
  await expect(page.getByRole('link', { name: 'Пользователи' })).toHaveCount(0);

  await page.getByRole('link', { name: 'Импорт CSV' }).click();
  await page.getByLabel('Журнал событий', { exact: true }).setInputFiles('../demo-data/control.csv');
  await page.getByLabel('Рабочие смены · необязательно').setInputFiles('../demo-data/control-shifts.csv');
  await page.getByRole('checkbox', { name: 'Синтетические данные' }).check();
  await page.getByRole('button', { name: 'Проверить CSV' }).click();
  await expect(page.getByText('Журнал прошёл проверку.')).toBeVisible();
  await expect(page.getByText('Смены прошли проверку.')).toBeVisible();
  await page.getByRole('button', { name: 'Импортировать', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'control.csv' })).toBeVisible();
  await page.getByRole('button', { name: 'Запустить анализ' }).click();
  await page.getByRole('button', { name: 'Рассчитать AS-IS' }).click();
  await expect(page.getByRole('heading', { name: 'Фактическая модель AS-IS' })).toBeVisible({ timeout: 30000 });
  await expect(page.locator('.react-flow__node')).toHaveCount(6);
  await page.getByRole('button', { name: 'Показатели', exact: true }).click();
  await expect(page.getByRole('row', { name: 'Среднее время заказа 92,5 мин' })).toBeVisible();
  await page.getByRole('button', { name: 'Узкие места', exact: true }).click();
  await expect(page.getByRole('row').filter({ hasText: 'Сборка' }).filter({ hasText: 'Длительность' })).toBeVisible();
  await page.getByRole('button', { name: 'Оптимизация', exact: true }).click();
  await page.getByLabel('Бюджет внедрения').fill('1000');
  await page.getByRole('button', { name: 'Рассчитать TO-BE' }).click();
  await expect(page.getByRole('heading', { name: 'Модель TO-BE · версия 1' })).toBeVisible();
  const modelPath = new URL(page.url()).pathname;
  await page.getByRole('button', { name: 'Сравнение AS-IS и TO-BE' }).click();
  await expect(page.getByRole('heading', { name: 'Сравнение показателей' })).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: 'Среднее время заказа' }).locator('.positive')).toBeVisible();
  await page.getByRole('button', { name: 'Согласование', exact: true }).click();
  await page.getByRole('button', { name: 'Отправить на согласование' }).click();
  await page.getByRole('button', { name: 'Подтвердить' }).click();
  await expect(page.getByText('Модель отправлена на согласование.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Утвердить', exact: true })).toHaveCount(0);
  expect(consoleErrors).toEqual([]);

  const manager = await browser.newPage();
  await login(manager, 'manager', 'ManagerDemo!2026');
  await expect(manager.getByRole('link', { name: 'Импорт CSV' })).toHaveCount(0);
  const token = await manager.evaluate(() => sessionStorage.getItem('logimind-token'));
  const denied = await manager.request.post('/api/v1/analyses', {
    headers: { Authorization: 'Bearer ' + token }, data: { dataset_id: 1 },
  });
  expect(denied.status()).toBe(403);
  await manager.goto(modelPath + '?tab=review');
  await manager.getByRole('button', { name: 'Утвердить', exact: true }).click();
  await manager.getByLabel('Комментарий').fill('Сценарий проверен на контрольных данных.');
  await manager.getByRole('button', { name: 'Подтвердить' }).click();
  await expect(manager.getByText('Решение сохранено.')).toBeVisible();
  await expect(manager.getByText('Сценарий проверен на контрольных данных.')).toBeVisible();

  const pdfReady = manager.waitForEvent('download');
  await manager.getByRole('button', { name: 'PDF', exact: true }).click();
  const pdf = await pdfReady;
  expect(pdf.suggestedFilename()).toMatch(/logimind-model-\d+\.pdf/);
  const saved = await pdf.path();
  expect((await readFile(saved)).subarray(0, 5).toString()).toBe('%PDF-');

  const csvReady = manager.waitForEvent('download');
  await manager.getByRole('button', { name: 'CSV', exact: true }).click();
  const csv = await csvReady;
  expect((await readFile(await csv.path(), 'utf8'))).toContain('avg_time,Среднее время заказа');
  await manager.close();
});

test('responsive dashboard and theme toggle', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await login(page, 'admin', 'AdminDemo!2026');
  await page.getByRole('button', { name: 'Открыть меню' }).click();
  await expect(page.getByRole('link', { name: 'Пользователи' })).toBeVisible();
  await page.getByRole('link', { name: 'Пользователи' }).click();
  await expect(page.getByRole('heading', { name: 'Пользователи', exact: true, level: 1 })).toBeVisible();
  await page.getByRole('button', { name: 'Светлая тема' }).click();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});
