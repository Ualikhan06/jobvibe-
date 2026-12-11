# JobVibe — Мобильное приложение для поиска вакансий, обучения и создания резюме
Авторы --- Медетбек Уалихан, Жамалдинов Пархатжан
**JobVibe** — Android-приложение на Kotlin + Jetpack Compose

## Основные возможности
- **Поиск вакансий в реальном времени** по ключевому слову, стеку или профессии, с выбором региона , сортировкой и фильтрацией по опыту работы.
- **Детальная карточка вакансии** с требованиями, форматом работы (Онлайн, Офлайн, Гибрид), зарплатой, ключевыми навыками.
- **Раздел «Обучение»** с планом ключевых навыков и подборкой бесплатных и платных курсов под выбранную профессию или стек.
- **Конструктор PDF-резюме** с пошаговым опросником, живым предпросмотром в двухколоночном шаблоне и экспортом в PDF через `WebView` + `PrintManager`.
- **Раздел «О приложении»** и заставка с логотипом.

## Технологический стек
- **Язык и UI**: Kotlin, Jetpack Compose, Material Design 3
- **Сеть и парсинг**: OkHttp 4, Retrofit 2, Gson, XmlPullParser
- **Асинхронность**: Kotlin Coroutines, StateFlow, ViewModel
- **Генерация PDF**: Android WebView + PrintManager

----Скрины----
<<table>
  <tr>
    <th align="center">Главный экран</th>
    <th align="center">Поиск вакансии</th>
    <th align="center">Обучение</th>
    <th align="center">Темная тема</th>
  </tr>
  <tr>
    <td align="center"><img src="https://github.com/user-attachments/assets/f8b5c961-e314-4cd7-a19b-249acc012009" width="220" alt="Главный экран"></td>
    <td align="center"><img src="https://github.com/user-attachments/assets/c37d4e5c-f632-4a59-97da-3eed6aa035fc" width="220" alt="Поиск вакансии"></td>
    <td align="center"><img src="https://github.com/user-attachments/assets/af2d030d-4c04-4f53-ae38-b9ba81273146" width="220" alt="Обучение"></td>
    <td align="center"><img src="https://github.com/user-attachments/assets/166b727c-c1bf-4e8a-88b1-0ced1d7cf9a7" width="220" alt="Темная тема"></td>
  </tr>
</table>
